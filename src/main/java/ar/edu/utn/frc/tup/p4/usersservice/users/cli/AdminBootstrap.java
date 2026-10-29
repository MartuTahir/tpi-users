package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AdminAccountCreatedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * RF-USR-01 - the initial ADMIN of a clean installation. Idempotent: only
 * created when no active ADMIN exists.
 *
 * Having no fixed default password is deliberate: a default password in the
 * repository is the same one in every installation.
 */
@Component
@ConditionalOnExpression("${users.bootstrap.enabled:true} && !${users.breakglass.run:false}")
// The constructor Javadoc needs one @param per dependency, which Checkstyle
// requires and PMD then counts as an oversized comment. Suppressed here, not
// trimmed: dropping the tags would only move the complaint to Checkstyle.
@SuppressWarnings("PMD.CommentSize")
public class AdminBootstrap implements ApplicationRunner {

    /** Logger for the bootstrap outcome. */
    private static final Logger LOG = LoggerFactory.getLogger(AdminBootstrap.class);

    /** Random bytes behind a generated bootstrap password. */
    private static final int GENERATED_PASSWORD_BYTES = 18;

    /** Repository used to check whether an active ADMIN exists. */
    private final UserRepository repo;

    /** Encoder applied to the bootstrap password. */
    private final PasswordEncoder encoder;

    /** Template that wraps the creation in a transaction. */
    private final TransactionTemplate tx;

    /** Publisher of the bootstrap audit event. */
    private final AccountEventPublisher events;

    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;

    /** Configured administrator email. */
    private final String email;

    /** Configured administrator password; empty means generate one. */
    private final String password;

    /** Configured administrator first names. */
    private final String firstNames;

    /** Configured administrator last names. */
    private final String lastNames;

    /** Serializes platform/organization primary-email claims. */
    private final UserEmailScopeGuard emailScopeGuard;

    /** Routine that gives the first platform administrator its explicit system pack. */
    private final InitialPackAssignment initialPacks;

    /** Source of the terms version in force, accepted up front by the platform administrator. */
    private final TermsVersionService termsVersions;

    /**
     * Creates the bootstrap runner with its collaborators and configuration.
     *
     * @param userRepository repository used to look for an existing ADMIN
     * @param passwordEncoder encoder applied to the bootstrap password
     * @param transactionTemplate template that wraps the creation in a transaction
     * @param eventPublisher publisher of the bootstrap audit event
     * @param topicProperties Kafka topic properties
     * @param scopeGuard serializes platform/organization primary-email claims
     * @param packAssignment initial permission-pack assignment routine
     * @param termsVersionService source of the terms version in force
     * @param bootstrapEmail configured administrator email
     * @param bootstrapPassword configured password, empty to generate one
     * @param adminFirstNames configured administrator first names
     * @param adminLastNames configured administrator last names
     */
    public AdminBootstrap(UserRepository userRepository, PasswordEncoder passwordEncoder,
                          TransactionTemplate transactionTemplate,
                          AccountEventPublisher eventPublisher,
                          KafkaTopicsProperties topicProperties,
                          UserEmailScopeGuard scopeGuard,
                          InitialPackAssignment packAssignment,
                          TermsVersionService termsVersionService,
                          @Value("${users.bootstrap.email}") String bootstrapEmail,
                          @Value("${users.bootstrap.password:}") String bootstrapPassword,
                          @Value("${users.bootstrap.first-names:Admin}") String adminFirstNames,
                          @Value("${users.bootstrap.last-names:Inicial}") String adminLastNames) {
        this.repo = userRepository;
        this.encoder = passwordEncoder;
        this.tx = transactionTemplate;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.emailScopeGuard = scopeGuard;
        this.initialPacks = packAssignment;
        this.termsVersions = termsVersionService;
        this.email = bootstrapEmail;
        this.password = bootstrapPassword;
        this.firstNames = adminFirstNames;
        this.lastNames = adminLastNames;
    }

    /**
     * Creates the initial administrator when no active ADMIN exists yet.
     *
     * @param args the application arguments, not used here
     */
    @Override
    public void run(ApplicationArguments args) {
        if (email == null || email.isBlank()) {
            LOG.info("ADMIN_BOOTSTRAP skipped: ADMIN_BOOTSTRAP_EMAIL is not configured.");
            return;
        }
        if (repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN) > 0) {
            return; // idempotent
        }
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        if (repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, normalizedEmail).isPresent()) {
            LOG.warn("ADMIN_BOOTSTRAP omitted: {} already exists in the platform namespace.", email);
            return;
        }

        boolean generated = password == null || password.isBlank();
        String clear = generated ? generate() : password;
        PasswordPolicy.validate(clear);

        tx.execute(s -> {
            // A platform account has no course terms, profile or guided tour: like every platform
            // administrator it starts with the terms in force accepted and onboarding resolved, otherwise
            // the account gates answer 403 to GET /me/capabilities and the console reads it as "no access".
            String currentTermsVersion = termsVersions.getActiveVersion()
                    .map(TermsVersion::getVersionCode).orElse(null);
            User admin = User.createAdmin(firstNames, lastNames, normalizedEmail, encoder.encode(clear),
                    currentTermsVersion);
            admin.resolveOnboardingNotApplicable();
            emailScopeGuard.assertAvailable(null, normalizedEmail, admin.getId());
            repo.saveAndFlush(admin);
            initialPacks.give(admin.getId(), FactoryPack.PLATFORM_SUPER_ADMIN);

            events.publish(topics.identityAuditEvents(), admin.getId().toString(), "ADMIN_BOOTSTRAP_CREATED", 1,
                    "user", admin.getId(),
                    new AdminAccountCreatedPayload(admin.getId().toString(), normalizedEmail));

            return admin.getId();
        });

        if (generated) {
            LOG.warn("""

                ====================================================================
                 INITIAL ADMIN CREATED (RF-USR-01)
                   email:    {}
                   password: {}
                 Shown only once. Must be changed on first login.
                 To set it yourself: ADMIN_BOOTSTRAP_PASSWORD env var.
                ====================================================================
                """, email, clear);
        }
    }

    private String generate() {
        byte[] bytes = new byte[GENERATED_PASSWORD_BYTES];
        new SecureRandom().nextBytes(bytes);
        return "Aa1" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}

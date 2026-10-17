package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TupAdminBootstrapProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AdminAccountCreatedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/** Idempotently seeds the first administrator for the TUP organization. */
@Component
@ConditionalOnExpression("${users.bootstrap.enabled:true} && !${users.breakglass.run:false}")
// Checkstyle requires a @param tag for each constructor dependency, exceeding PMD's Javadoc size cap.
@SuppressWarnings("PMD.CommentSize")
public class TupAdminBootstrap implements ApplicationRunner {

    /** Logger for startup seed outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(TupAdminBootstrap.class);
    /** Random bytes used when the seed password is generated. */
    private static final int GENERATED_PASSWORD_BYTES = 18;

    /** User persistence for creating the initial administrator. */
    private final UserRepository users;
    /** Organization persistence for resolving TUP. */
    private final OrganizationRepository organizations;
    /** Password encoder used before persistence. */
    private final PasswordEncoder encoder;
    /** Transactional account-event publisher. */
    private final AccountEventPublisher events;
    /** Kafka topic catalogue. */
    private final KafkaTopicsProperties topics;
    /** Cross-scope email uniqueness guard. */
    private final UserEmailScopeGuard emailScopeGuard;
    /** Environment-backed settings for the initial TUP administrator. */
    private final TupAdminBootstrapProperties properties;

    /**
     * Creates the TUP bootstrap with repositories, event publisher and credentials.
     *
     * @param userRepository user persistence
     * @param organizationRepository organization persistence
     * @param passwordEncoder password hashing service
     * @param eventPublisher transactional account-event publisher
     * @param topicProperties Kafka topic catalogue
     * @param scopeGuard cross-scope email uniqueness guard
     * @param bootstrapProperties environment-backed seed settings
     */
    public TupAdminBootstrap(UserRepository userRepository,
                             OrganizationRepository organizationRepository,
                             PasswordEncoder passwordEncoder,
                             AccountEventPublisher eventPublisher,
                             KafkaTopicsProperties topicProperties,
                             UserEmailScopeGuard scopeGuard,
                             TupAdminBootstrapProperties bootstrapProperties) {
        this.users = userRepository;
        this.organizations = organizationRepository;
        this.encoder = passwordEncoder;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.emailScopeGuard = scopeGuard;
        this.properties = bootstrapProperties;
    }

    /** Creates the first TUP ADMIN when its environment configuration is present. */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String email = properties.email();
        if (email == null || email.isBlank()) {
            LOG.info("TUP_ADMIN_BOOTSTRAP skipped: TUP_ADMIN_BOOTSTRAP_EMAIL is not configured.");
            return;
        }
        Organization tup = organizations.findBySlug("tup")
                .orElseThrow(() -> new IllegalStateException("The V106 TUP organization seed is missing."));
        if (users.countByOrganizationIdAndRoleAndDeletedAtIsNull(tup.getId(), Role.ADMIN) > 0) {
            return;
        }

        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        if (users.findByOrganizationIdAndEmailAndDeletedAtIsNull(tup.getId(), normalizedEmail).isPresent()) {
            LOG.warn("TUP_ADMIN_BOOTSTRAP omitted: {} already exists in TUP with another role.", email);
            return;
        }

        boolean generated = properties.password() == null || properties.password().isBlank();
        String clear = generated ? generate() : properties.password();
        PasswordPolicy.validate(clear);
        User admin = User.createAdminForOrganization(tup.getId(), properties.firstNames(), properties.lastNames(),
                normalizedEmail, encoder.encode(clear), properties.termsVersion());
        emailScopeGuard.assertAvailable(tup.getId(), normalizedEmail, admin.getId());
        users.saveAndFlush(admin);
        events.publish(topics.identityAuditEvents(), admin.getId().toString(), "ADMIN_BOOTSTRAP_CREATED", 1,
                "user", admin.getId(), new AdminAccountCreatedPayload(admin.getId().toString(), normalizedEmail));

        if (generated) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    LOG.warn("TUP initial ADMIN created; email: {}; generated password shown only once: {}",
                            email, clear);
                }
            });
        }
    }

    private String generate() {
        byte[] bytes = new byte[GENERATED_PASSWORD_BYTES];
        new SecureRandom().nextBytes(bytes);
        return "Aa1" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}

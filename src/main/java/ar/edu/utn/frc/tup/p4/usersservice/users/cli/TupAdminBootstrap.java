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
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.Locale;

/** Idempotently seeds the first administrator for the TUP organization. */
@Component
@ConditionalOnExpression("${users.bootstrap.enabled:true} && !${users.breakglass.run:false}")
// Checkstyle requires a @param tag for each constructor dependency, exceeding PMD's Javadoc size cap.
@SuppressWarnings("PMD.CommentSize")
public class TupAdminBootstrap implements ApplicationRunner {

    /** Logger for startup seed outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(TupAdminBootstrap.class);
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
    /** Routine that gives the first TUP administrator its explicit system pack. */
    private final InitialPackAssignment initialPacks;
    /** Environment-backed settings for the initial TUP administrator. */
    private final TupAdminBootstrapProperties properties;

    /**
     * Creates the TUP bootstrap with repositories, event publisher and credentials.
     *
     * @param repositories TUP user and organization persistence
     * @param passwordEncoder password hashing service
     * @param eventPublisher transactional account-event publisher
     * @param topicProperties Kafka topic catalogue
     * @param scopeGuard cross-scope email uniqueness guard
     * @param packAssignment initial permission-pack assignment routine
     * @param bootstrapProperties environment-backed seed settings
     */
    public TupAdminBootstrap(TupBootstrapRepositories repositories,
                             PasswordEncoder passwordEncoder,
                             AccountEventPublisher eventPublisher,
                             KafkaTopicsProperties topicProperties,
                             UserEmailScopeGuard scopeGuard,
                             InitialPackAssignment packAssignment,
                             TupAdminBootstrapProperties bootstrapProperties) {
        this.users = repositories.users();
        this.organizations = repositories.organizations();
        this.encoder = passwordEncoder;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.emailScopeGuard = scopeGuard;
        this.initialPacks = packAssignment;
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
        String clear = properties.password();
        if (clear == null || clear.isBlank()) {
            throw new IllegalStateException("TUP_ADMIN_BOOTSTRAP_PASSWORD must be configured securely.");
        }
        PasswordPolicy.validate(clear);
        Organization tup = organizations.findBySlug("tup")
                .orElseThrow(() -> new IllegalStateException("The V125 TUP organization seed is missing."));
        if (users.countByOrganizationIdAndRoleAndDeletedAtIsNull(tup.getId(), Role.ADMIN) > 0) {
            return;
        }

        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        if (users.findByOrganizationIdAndEmailAndDeletedAtIsNull(tup.getId(), normalizedEmail).isPresent()) {
            LOG.warn("TUP_ADMIN_BOOTSTRAP omitted: the configured address already exists in TUP.");
            return;
        }

        User admin = User.createAdminForOrganization(tup.getId(), properties.firstNames(), properties.lastNames(),
                normalizedEmail, encoder.encode(clear), properties.termsVersion());
        emailScopeGuard.assertAvailable(tup.getId(), normalizedEmail, admin.getId());
        users.saveAndFlush(admin);
        initialPacks.give(admin.getId(), FactoryPack.ORG_ADMIN);
        events.publish(topics.identityAuditEvents(), admin.getId().toString(), "ADMIN_BOOTSTRAP_CREATED", 1,
                "user", admin.getId(), new AdminAccountCreatedPayload(admin.getId().toString(), normalizedEmail));

    }
}

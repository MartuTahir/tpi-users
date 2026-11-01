package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AdminAccountCreatedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Provides the audited RF-ROL-04 command for recovering administrator access.
 * It intentionally has no HTTP endpoint and is reserved for installations
 * left without an active administrator.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class AdminRecoveryCommand {

    /** Security audit logger for break-glass use. */
    private static final Logger LOG = LoggerFactory.getLogger(AdminRecoveryCommand.class);

    /** Persists the recovered administrator account. */
    private final UserRepository repo;
    /** Verifies the installation secret and hashes the new password. */
    private final PasswordEncoder encoder;
    /** Configured hash of the installation recovery secret. */
    private final String secretHash;
    /** Serializes platform/organization primary-email claims. */
    private final UserEmailScopeGuard emailScopeGuard;

    /** Template that wraps the creation in a transaction. */
    private final TransactionTemplate tx;
    /** Publisher of the break-glass audit event. */
    private final AccountEventPublisher events;
    /** Publisher of break-glass e-mail alerts. */
    private final NotificationEventPublisher mails;
    /** Gives the recovered administrator the platform super-admin pack. */
    private final InitialPackAssignment initialPacks;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;

    /**
     * Creates the recovery command from its persistence and security dependencies.
     *
     * @param repoDependency user repository
     * @param passwordEncoder password verifier and encoder
     * @param configuredSecretHash hash of the installation recovery secret
     * @param transactionTemplate template that wraps the creation in a transaction
     * @param eventPublisher publisher of the break-glass audit event
     * @param notificationPublisher publisher of break-glass e-mail alerts
     * @param topicProperties Kafka topic properties
     * @param scopeGuard serializes platform/organization primary-email claims
     * @param packAssignment initial permission-pack assignment routine
     */
    public AdminRecoveryCommand(UserRepository repoDependency, PasswordEncoder passwordEncoder,
                                @Value("${users.breakglass.secret-hash:}") String configuredSecretHash,
                                TransactionTemplate transactionTemplate,
                                AccountEventPublisher eventPublisher,
                                NotificationEventPublisher notificationPublisher,
                                KafkaTopicsProperties topicProperties,
                                UserEmailScopeGuard scopeGuard,
                                InitialPackAssignment packAssignment) {
        this.repo = repoDependency;
        this.encoder = passwordEncoder;
        this.secretHash = configuredSecretHash;
        this.tx = transactionTemplate;
        this.events = eventPublisher;
        this.mails = notificationPublisher;
        this.topics = topicProperties;
        this.emailScopeGuard = scopeGuard;
        this.initialPacks = packAssignment;
    }

    // Subclasses overriding this operation must retain secret and password
    // validation, synchronous persistence, and the break-glass audit alert.
    /**
     * Creates an administrator after validating the installation secret.
     *
     * @param secret installation recovery secret
     * @param firstNames administrator first names
     * @param lastNames administrator last names
     * @param email administrator email address
     * @param password administrator plain-text password
     * @return identifier of the recovered administrator account
     * @throws SecurityException if the installation secret is absent or invalid
     */
    public UUID recover(String secret, String firstNames, String lastNames,
                        String email, String password) {
        // Point 1 of the RF: installation secret, compared against a hash.
        if (secretHash.isBlank() || !encoder.matches(secret, secretHash)) {
            throw new SecurityException("Invalid installation secret.");
        }
        PasswordPolicy.validate(password);

        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        UUID id = tx.execute(s -> {
            // DEC-T08: the recovered administrator accepts the global terms on first login.
            User admin = User.createAdmin(firstNames, lastNames, normalizedEmail, encoder.encode(password), null);
            // A platform account has no guided tour: like AdminBootstrap, onboarding is resolved here, so
            // accepting the terms is the only gate left. The ONBOARDING gate is checked before TERMS and
            // the platform console has no onboarding screen to clear it.
            admin.resolveOnboardingNotApplicable();
            emailScopeGuard.assertAvailable(null, normalizedEmail, admin.getId());
            repo.saveAndFlush(admin);
            // Authorization is pack-based, not role-based: without the pack the recovered ADMIN has no
            // platform permission. The pack must already be seeded (the seeder is off in break-glass mode);
            // if it is not, the whole recovery rolls back instead of leaving a powerless account.
            initialPacks.give(admin.getId(), FactoryPack.PLATFORM_SUPER_ADMIN);

            events.publish(topics.identityAuditEvents(), admin.getId().toString(), "ADMIN_BREAKGLASS_RECOVERY", 1,
                    "user", admin.getId(),
                    new AdminAccountCreatedPayload(admin.getId().toString(), normalizedEmail));

            return admin.getId();
        });

        alert(id);
        return id;
    }

    /**
     * DEC-32 - log and e-mail alerts. The admin IS created regardless.
     *
     * @param adminId identifier of the created administrator
     */
    private void alert(UUID adminId) {
        LOG.error("BREAKGLASS_USED adminCreated={}", adminId);
        try {
            tx.executeWithoutResult(status ->
                    repo.findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List.of(Role.ADMIN))
                            .stream()
                            .filter(admin -> !admin.getId().equals(adminId))
                            .forEach(admin -> mails.send(
                                    EmailType.BREAKGLASS_ALERT,
                                    admin.getId(),
                                    admin.getEmail(),
                                    Map.of("adminId", adminId.toString()))));
        } catch (Exception exception) {
            LOG.error("BREAKGLASS_ALERT_FAILED adminCreated={}; the ADMIN was created",
                    adminId, exception);
        }
    }
}

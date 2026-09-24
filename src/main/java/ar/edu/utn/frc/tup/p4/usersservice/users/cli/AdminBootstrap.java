package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

/**
 * RF-USR-01 - the initial ADMIN of a clean installation. Idempotent: only
 * created when no active ADMIN exists.
 *
 * Having no fixed default password is deliberate: a default password in the
 * repository is the same one in every installation.
 */
@Component
@ConditionalOnProperty(name = "users.bootstrap.enabled", havingValue = "true", matchIfMissing = true)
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

    /** Terms version the created administrator accepts. */
    private final String currentTermsVersion;

    /**
     * Creates the bootstrap runner with its collaborators and configuration.
     *
     * @param userRepository repository used to look for an existing ADMIN
     * @param passwordEncoder encoder applied to the bootstrap password
     * @param transactionTemplate template that wraps the creation in a transaction
     * @param eventPublisher publisher of the bootstrap audit event
     * @param topicProperties Kafka topic properties
     * @param bootstrapEmail configured administrator email
     * @param bootstrapPassword configured password, empty to generate one
     * @param adminFirstNames configured administrator first names
     * @param adminLastNames configured administrator last names
     * @param termsVersion terms version the created administrator accepts
     */
    public AdminBootstrap(UserRepository userRepository, PasswordEncoder passwordEncoder,
                          TransactionTemplate transactionTemplate,
                          AccountEventPublisher eventPublisher,
                          KafkaTopicsProperties topicProperties,
                          @Value("${users.bootstrap.email:admin@frc.utn.edu.ar}") String bootstrapEmail,
                          @Value("${users.bootstrap.password:}") String bootstrapPassword,
                          @Value("${users.bootstrap.first-names:Admin}") String adminFirstNames,
                          @Value("${users.bootstrap.last-names:Inicial}") String adminLastNames,
                          @Value("${users.legal.terms-version}") String termsVersion) {
        this.repo = userRepository;
        this.encoder = passwordEncoder;
        this.tx = transactionTemplate;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.email = bootstrapEmail;
        this.password = bootstrapPassword;
        this.firstNames = adminFirstNames;
        this.lastNames = adminLastNames;
        this.currentTermsVersion = termsVersion;
    }

    /**
     * The audit event of the initial ADMIN being created, on the topic this
     * service owns.
     *
     * @param userId the id of the created administrator account
     * @param email  the administrator email
     */
    public record AdminBootstrapCreatedPayload(String userId, String email) {
        /**
         * Validates that no field is null.
         *
         * @param userId the id of the created administrator account
         * @param email  the administrator email
         */
        public AdminBootstrapCreatedPayload {
            Objects.requireNonNull(userId, "userId is required");
            Objects.requireNonNull(email, "email is required");
        }
    }

    /**
     * Creates the initial administrator when no active ADMIN exists yet.
     *
     * @param args the application arguments, not used here
     */
    @Override
    public void run(ApplicationArguments args) {
        if (repo.countByRoleAndDeletedAtIsNull(Role.ADMIN) > 0) {
            return; // idempotent
        }
        if (repo.findByEmailAndDeletedAtIsNull(email.toLowerCase(Locale.ROOT)).isPresent()) {
            LOG.warn("ADMIN_BOOTSTRAP omitted: {} already exists with another role.", email);
            return;
        }

        boolean generated = password.isBlank();
        String clear = generated ? generate() : password;
        PasswordPolicy.validate(clear);

        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        tx.execute(s -> {
            User admin = User.createAdmin(firstNames, lastNames, normalizedEmail,
                    encoder.encode(clear), currentTermsVersion);
            repo.saveAndFlush(admin);

            events.publish(topics.userEvents(), admin.getId().toString(), "ADMIN-BOOTSTRAP-CREATED", 1,
                    "user", admin.getId(),
                    new AdminBootstrapCreatedPayload(admin.getId().toString(), normalizedEmail));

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
        byte[] b = new byte[GENERATED_PASSWORD_BYTES];
        new SecureRandom().nextBytes(b);
        return "Aa1" + Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}

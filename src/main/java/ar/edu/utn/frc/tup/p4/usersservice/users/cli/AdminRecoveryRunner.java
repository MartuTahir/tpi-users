package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Server-only entry point for one-time administrator recovery.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "users.breakglass.run", havingValue = "true")
// The constructor Javadoc needs one @param per dependency, which Checkstyle
// requires and PMD then counts as an oversized comment.
@SuppressWarnings("PMD.CommentSize")
public class AdminRecoveryRunner implements ApplicationRunner {

    /** Logger for the one-time recovery outcome. */
    private static final Logger LOG = LoggerFactory.getLogger(AdminRecoveryRunner.class);

    /** Recovery operation that validates and creates the administrator. */
    private final AdminRecoveryCommand recovery;
    /** Application context closed after the one-time operation. */
    private final ConfigurableApplicationContext context;
    /** Plain installation secret supplied only to this process. */
    private final String secret;
    /** E-mail of the recovered administrator. */
    private final String email;
    /** Temporary password of the recovered administrator. */
    private final String password;

    /**
     * Creates the one-time server runner.
     *
     * @param recoveryCommand recovery operation
     * @param applicationContext application context to close after completion
     * @param recoverySecret plain installation secret for this execution
     * @param recoveryEmail e-mail of the new administrator
     * @param recoveryPassword temporary password of the new administrator
     */
    public AdminRecoveryRunner(
            AdminRecoveryCommand recoveryCommand,
            ConfigurableApplicationContext applicationContext,
            @Value("${ADMIN_BREAKGLASS_SECRET:}") String recoverySecret,
            @Value("${ADMIN_BREAKGLASS_EMAIL:}") String recoveryEmail,
            @Value("${ADMIN_BREAKGLASS_PASSWORD:}") String recoveryPassword) {
        this.recovery = recoveryCommand;
        this.context = applicationContext;
        this.secret = recoverySecret;
        this.email = recoveryEmail;
        this.password = recoveryPassword;
    }

    /**
     * Creates the administrator and stops this recovery process.
     *
     * @param args application arguments, not used
     */
    @Override
    public void run(ApplicationArguments args) {
        requireValue(secret, "ADMIN_BREAKGLASS_SECRET");
        requireValue(email, "ADMIN_BREAKGLASS_EMAIL");
        requireValue(password, "ADMIN_BREAKGLASS_PASSWORD");

        var adminId = recovery.recover(
                secret,
                "Administrador",
                "Recuperación",
                email,
                password);
        LOG.info("ADMIN_BREAKGLASS_RECOVERY_COMPLETED adminCreated={}", adminId);
        context.close();
    }

    private void requireValue(String value, String variableName) {
        if (value.isBlank()) {
            throw new IllegalStateException(variableName + " is required in break-glass mode.");
        }
    }
}

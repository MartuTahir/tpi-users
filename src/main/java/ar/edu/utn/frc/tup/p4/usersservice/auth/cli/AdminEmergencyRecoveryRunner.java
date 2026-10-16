package ar.edu.utn.frc.tup.p4.usersservice.auth.cli;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyRecoveryService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.WebApplicationContext;

import java.io.Console;
import java.util.Arrays;
import java.util.UUID;

/** Interactive installation-only issuance without credential arguments. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "users.admin-emergency-recovery.run", havingValue = "true")
public final class AdminEmergencyRecoveryRunner implements ApplicationRunner {

    /** Issues for an existing account under the installation secret. */
    private final AdminEmergencyRecoveryService recovery;
    /** Closed on success and failure; the command is not a long-running server. */
    private final ConfigurableApplicationContext context;

    /**
     * Wires the restricted entry point.
     * @param recoveryService emergency issuance
     * @param applicationContext one-shot process context
     */
    public AdminEmergencyRecoveryRunner(AdminEmergencyRecoveryService recoveryService,
            ConfigurableApplicationContext applicationContext) {
        this.recovery = recoveryService;
        this.context = applicationContext;
    }

    /** Reads credentials without echo and reveals the committed code once. */
    @Override
    public void run(ApplicationArguments args) {
        try (context) {
            Console console = System.console();
            if (context instanceof WebApplicationContext || console == null) {
                throw new IllegalStateException("Emergency recovery requires a non-web process and an interactive console.");
            }
            UUID userId = UUID.fromString(console.readLine("Existing ADMIN UUID: "));
            String confirmation = console.readLine("Independently verify the target identity, then type VERIFIED: ");
            if (!"VERIFIED".equals(confirmation)) {
                throw new SecurityException("Independent identity verification is required.");
            }
            char[] secret = console.readPassword("Installation recovery secret: ");
            if (secret == null) {
                throw new SecurityException("Emergency recovery denied.");
            }
            try {
                var issued = recovery.issue(userId, new String(secret));
                console.printf("Recovery reference: %s%nExpires at: %s%nCode (shown once): %s%n",
                        issued.reference(), issued.expiresAt(), issued.code());
            } finally {
                Arrays.fill(secret, '\0');
            }
        }
    }
}

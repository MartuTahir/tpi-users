package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Reads the invitation code a student registered with, and counts the roster
 * re-checks made for them. Both live in Redis, expiring with the same window.
 * <p>
 * The key format is a COPY of {@code RegistrationService.invitationKey} and
 * must stay in sync with it until that class uses this store.
 */
@Component
public class InvitationCodeStore {

    /** Logs a failed attempt record, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationCodeStore.class);

    /** Stores the code and the attempt counter. */
    private final EphemeralTokenService ephemeral;

    /** How long the counter lives: the same window as the invitation code. */
    private final Duration window;

    /**
     * @param ephemeralTokens the Redis boundary
     * @param registrationProperties registration settings (invitation code TTL)
     */
    public InvitationCodeStore(
            EphemeralTokenService ephemeralTokens,
            RegistrationProperties registrationProperties) {
        this.ephemeral = ephemeralTokens;
        this.window = registrationProperties.invitationTtl();
    }

    /**
     * @param email the student's institutional email
     * @return the invitation code, or empty when it expired or was never saved
     */
    public Optional<String> read(String email) {
        return ephemeral.find("invitacion:" + email);
    }

    /**
     * @param email the student's institutional email
     * @return how many re-checks were already counted, 0 when none
     */
    public int attempts(String email) {
        return ephemeral.find(attemptsKey(email)).map(InvitationCodeStore::parse).orElse(0);
    }

    /**
     * Counts one more re-check. Not atomic: N racing instances undercount by
     * up to N-1 per tick, granting extra attempts bounded by the 7-day TTL.
     *
     * @param email the student's institutional email
     */
    public void recordAttempt(String email) {
        // A Redis failure here must not escape into the reconciler's job.
        try {
            ephemeral.save(attemptsKey(email), Integer.toString(attempts(email) + 1), window);
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_RECORD_FAILED cause={}", e.getClass().getSimpleName());
        }
    }

    private static String attemptsKey(String email) {
        return "invitacion-intentos:" + email;
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads the invitation code a student registered with, and counts the roster
 * re-checks made for them. Both live in Redis, expiring with the same window.
 * <p>
 * The key format is a COPY of {@code RegistrationService.invitationKey} and
 * must stay in sync with it until that class uses this store.
 */
@Component
public final class InvitationCodeStore {

    /** Logs a failed attempt record, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationCodeStore.class);

    /** Stores the code and the attempt counter. */
    private final EphemeralTokenService ephemeral;

    /** How long the counter lives: the same window as the invitation code. */
    private final Duration window;

    /** Creates the Redis-backed invitation code reader.
     *
     * @param ephemeralTokens Redis-backed values and rate limits
     * @param registrationProperties registration and invitation-code settings
     */
    public InvitationCodeStore(
            EphemeralTokenService ephemeralTokens,
            RegistrationProperties registrationProperties) {
        this.ephemeral = ephemeralTokens;
        this.window = registrationProperties.invitationTtl();
    }

    /** Reads a platform invitation code.
     *
     * @param email the student's institutional email
     * @return the code, or empty if it expired or was never saved
     */
    public Optional<String> read(String email) {
        return read(null, email);
    }

    /** Reads an invitation code in the specified organization.
     *
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     * @return the code, or empty if it expired or was never saved
     */
    public Optional<String> read(UUID organizationId, String email) {
        return ephemeral.find(codeKey(organizationId, email));
    }

    /** Reads the platform re-check count.
     *
     * @param email the student's institutional email
     * @return the number of counted re-checks, or zero when none were recorded
     */
    public int attempts(String email) {
        return attempts(null, email);
    }

    /** Reads the re-check count in the specified organization.
     *
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     * @return the number of counted re-checks, or zero when none were recorded
     */
    public int attempts(UUID organizationId, String email) {
        return ephemeral.find(attemptsKey(organizationId, email)).map(InvitationCodeStore::parse).orElse(0);
    }

    /** Counts one more platform roster re-check.
     *
     * <p>The update is not atomic. Concurrent instances can undercount by at
     * most one attempt per racing instance, bounded by the invitation TTL.
     *
     * @param email the student's institutional email
     */
    public void recordAttempt(String email) {
        recordAttempt(null, email);
    }

    /** Counts one more roster re-check in the specified organization.
     *
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     */
    public void recordAttempt(UUID organizationId, String email) {
        // A Redis failure here must not escape into the reconciler's job.
        try {
            ephemeral.save(attemptsKey(organizationId, email),
                    Integer.toString(attempts(organizationId, email) + 1), window);
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_RECORD_FAILED cause={}", e.getClass().getSimpleName());
        }
    }

    private static String codeKey(UUID organizationId, String email) {
        return "invitacion:" + namespace(organizationId) + ":" + email;
    }

    private static String attemptsKey(UUID organizationId, String email) {
        return "invitacion-intentos:" + namespace(organizationId) + ":" + email;
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

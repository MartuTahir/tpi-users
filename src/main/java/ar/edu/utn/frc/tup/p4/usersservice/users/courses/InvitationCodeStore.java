package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Reads invitation codes and atomically reserves roster re-check attempts.
 * Both Redis keys use the same organization namespace and TTL as registration.
 */
@Component
public final class InvitationCodeStore {

    /** Logs a failed attempt reservation or refund, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationCodeStore.class);

    /** Stores the code and the attempt counter. */
    private final EphemeralTokenService ephemeral;

    /** The counter lives as long as the invitation code, whatever Backoffice says now. */
    private final DynamicParameters dynamicParameters;

    /** Creates the Redis-backed invitation code reader.
     * @param ephemeralTokens Redis-backed values and rate limits
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public InvitationCodeStore(EphemeralTokenService ephemeralTokens,
                               DynamicParameters dynamicParametersCache) {
        this.ephemeral = ephemeralTokens;
        this.dynamicParameters = dynamicParametersCache;
    }

    /** Reads a platform invitation code.
     * @param email the student's institutional email
     * @return the code, or empty if it expired or was never saved
     */
    public Optional<String> read(String email) {
        return read(null, email);
    }

    /** Reads an invitation code in the specified organization.
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     * @return the code, or empty if it expired or was never saved
     */
    public Optional<String> read(UUID organizationId, String email) {
        return ephemeral.find(codeKey(organizationId, email));
    }

    /** Reads the platform re-check count.
     * @param email the student's institutional email
     * @return the number of counted re-checks, or zero when none were recorded
     */
    public int attempts(String email) {
        return attempts(null, email);
    }

    /** Reads the re-check count in the specified organization.
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     * @return the number of counted re-checks, or zero when none were recorded
     */
    public int attempts(UUID organizationId, String email) {
        return ephemeral.find(attemptsKey(organizationId, email))
                .map(InvitationCodeStore::parse).orElse(0);
    }

    /** Atomically reserves a platform roster re-check.
     * @param email the student's institutional email
     * @return the count after this attempt, or empty when Redis failed
     */
    public OptionalLong recordAttempt(String email) {
        return recordAttempt(null, email);
    }

    /** Atomically reserves a re-check in the specified organization.
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     * @return the count after this attempt, or empty when Redis failed
     */
    public OptionalLong recordAttempt(UUID organizationId, String email) {
        try {
            return OptionalLong.of(ephemeral.increment(attemptsKey(organizationId, email),
                    dynamicParameters.invitationTtl()));
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_RECORD_FAILED cause={}", e.getClass().getSimpleName());
            return OptionalLong.empty();
        }
    }

    /** Gives back an attempt that Courses did not answer.
     * @param email the student's institutional email
     */
    public void refundAttempt(String email) {
        refundAttempt(null, email);
    }

    /** Gives back an attempt that Courses did not answer.
     * @param organizationId organization scope, or null for the platform namespace
     * @param email the student's institutional email
     */
    public void refundAttempt(UUID organizationId, String email) {
        try {
            ephemeral.decrement(attemptsKey(organizationId, email));
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_REFUND_FAILED cause={}", e.getClass().getSimpleName());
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

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

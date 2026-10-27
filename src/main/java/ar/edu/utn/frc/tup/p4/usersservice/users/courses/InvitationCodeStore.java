package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * Reads the invitation code a student registered with, and counts the roster
 * re-checks made for them. Both live in Redis, expiring with the same window.
 * <p>
 * The key format is a COPY of {@code RegistrationService.invitationKey} and
 * must stay in sync with it until that class uses this store.
 */
@Component
public class InvitationCodeStore {

    /** Logs a failed attempt record or refund, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationCodeStore.class);

    /** Stores the code and the attempt counter. */
    private final EphemeralTokenService ephemeral;

    /** The counter lives as long as the invitation code, whatever Backoffice says now. */
    private final DynamicParameters dynamicParameters;

    /**
     * @param ephemeralTokens the Redis boundary
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public InvitationCodeStore(
            EphemeralTokenService ephemeralTokens,
            DynamicParameters dynamicParametersCache) {
        this.ephemeral = ephemeralTokens;
        this.dynamicParameters = dynamicParametersCache;
    }

    /**
     * @param email the student's institutional email
     * @return the invitation code, or empty when it expired or was never saved
     */
    public Optional<String> read(String email) {
        return ephemeral.find("invitacion:" + email);
    }

    /**
     * A plain read, NOT atomic: it must never decide whether to call Courses,
     * that is what {@link #recordAttempt} is for. It exists so tests can look
     * at the counter, hence package-private.
     *
     * @param email the student's institutional email
     * @return how many re-checks were already counted, 0 when none
     */
    int attempts(String email) {
        return ephemeral.find(attemptsKey(email)).map(InvitationCodeStore::parse).orElse(0);
    }

    // Atomic (a Redis INCR): racing instances never undercount, and each
    // caller gets its own value. The reconciler increments FIRST and calls
    // Courses only when the result is within the budget, so two instances can
    // no longer both read "one attempt left" and both call. While a call is in
    // flight the counter is one ahead of the answers received (a refund, if any,
    // comes after the call), so a value over the budget does not mean the budget
    // is spent: only the instance holding the last attempt decides that.
    // The TTL is set when the counter is created and never
    // slides: the budget window runs from the first attempt, not the latest.
    // A Redis failure never escapes into the job: empty means "no attempt
    // could be reserved this tick", and the caller must not call Courses.
    /**
     * Counts one more re-check and returns the count after it.
     *
     * @param email the student's institutional email
     * @return the count AFTER this attempt, or empty when Redis failed
     */
    public OptionalLong recordAttempt(String email) {
        try {
            return OptionalLong.of(ephemeral.increment(attemptsKey(email), dynamicParameters.invitationTtl()));
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_RECORD_FAILED cause={}", e.getClass().getSimpleName());
            return OptionalLong.empty();
        }
    }

    // Atomic too; a Redis failure is only logged: at worst one attempt is lost.
    /**
     * Gives back an attempt that Courses never answered, so an outage does
     * not spend the budget.
     *
     * @param email the student's institutional email
     */
    public void refundAttempt(String email) {
        try {
            ephemeral.decrement(attemptsKey(email));
        } catch (RuntimeException e) {
            LOG.warn("INVITATION_ATTEMPT_REFUND_FAILED cause={}", e.getClass().getSimpleName());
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

package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;
import java.util.Objects;

/**
 * Bulk course-invitation settings bound from {@code users.invitations}.
 * @param maxCodeAttempts wrong course codes per (cohort, e-mail) before the token is burned
 * @param batchSize e-mails resolved per {@code IN} query and chunked per roster
 * @param maxEntriesPerEvent safety ceiling of entries in one E1; the producer
 *        contract fixes 200, this default sits above it and turns abuse into poison
 * @param maxLinkTtl ceiling for the TTL Cursos asks for (30 days); the cohort
 *        revocation set gets this same TTL, so it never expires before a link
 * @param attemptsTtl how long the wrong-code counter survives; at least
 *        {@code maxLinkTtl}, so the budget never resets while a link is live
 * @param rate per-token budgets of the public endpoints
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
@ConfigurationProperties(prefix = "users.invitations")
public record InvitationProperties(
        @Name("max-code-attempts") @DefaultValue("5") int maxCodeAttempts,
        @Name("batch-size") @DefaultValue("500") int batchSize,
        @Name("max-entries-per-event") @DefaultValue("500") int maxEntriesPerEvent,
        @Name("max-link-ttl") @DefaultValue("P30D") Duration maxLinkTtl,
        @Name("attempts-ttl") @DefaultValue("P30D") Duration attemptsTtl,
        Rate rate) {

    /** ISO-8601 default for the public budgets measured in minutes. */
    private static final String FIFTEEN_MINUTE_RATE_WINDOW = "PT15M";

    /** Smallest link TTL Usuarios accepts, whatever Cursos asks for. */
    private static final Duration MIN_LINK_TTL = Duration.ofHours(1);

    /** Smallest value accepted for the counts below. */
    private static final int MIN_POSITIVE = 1;

    /**
     * Fails the startup, naming the property, on a value that would either
     * disable the feature or hand out links the contract does not allow.
     */
    public InvitationProperties {
        if (maxCodeAttempts < MIN_POSITIVE) {
            throw new IllegalArgumentException("users.invitations.max-code-attempts must be positive");
        }
        if (batchSize < MIN_POSITIVE) {
            throw new IllegalArgumentException("users.invitations.batch-size must be positive");
        }
        if (maxEntriesPerEvent < MIN_POSITIVE) {
            throw new IllegalArgumentException("users.invitations.max-entries-per-event must be positive");
        }
        if (maxLinkTtl == null || maxLinkTtl.compareTo(MIN_LINK_TTL) < 0) {
            throw new IllegalArgumentException("users.invitations.max-link-ttl must be at least 1 hour");
        }
        if (attemptsTtl == null || attemptsTtl.isZero() || attemptsTtl.isNegative()) {
            throw new IllegalArgumentException("users.invitations.attempts-ttl must be a positive duration");
        }
        // The counter must outlive the longest link the service can issue:
        // a shorter TTL would reset the wrong-code budget while a token is
        // still redeemable.
        if (attemptsTtl.compareTo(maxLinkTtl) < 0) {
            throw new IllegalArgumentException(
                    "users.invitations.attempts-ttl must be at least users.invitations.max-link-ttl");
        }
        Objects.requireNonNull(rate, "users.invitations.rate is required");
    }

    /**
     * Counters per token of the public endpoints. The gateway still rate limits
     * by IP; these budgets live next to the token so changing IP does not
     * reset them.
     * @param registerMax registrations allowed per token and window
     * @param registerWindow window of {@code registerMax}
     * @param avatarMax avatar uploads allowed per token and window
     * @param avatarWindow window of {@code avatarMax}
     * @param resendOtpMax OTP resends allowed per token and window
     * @param resendOtpWindow window of {@code resendOtpMax}
     * @param verifyOtpMax OTP verifications allowed per token and window
     * @param verifyOtpWindow window of {@code verifyOtpMax}
     * @param peekMax peeks allowed per token and window
     * @param peekWindow window of {@code peekMax}
     * @param redeemMax redeems allowed per token and window
     * @param redeemWindow window of {@code redeemMax}
     */
    @SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveParameterList"})
    // Flat configuration binding keeps each endpoint budget independently configurable.
    public record Rate(
            @Name("register-max") @DefaultValue("10") int registerMax,
            @Name("register-window") @DefaultValue("PT1H") Duration registerWindow,
            @Name("avatar-max") @DefaultValue("10") int avatarMax,
            @Name("avatar-window") @DefaultValue("PT1H") Duration avatarWindow,
            @Name("resend-otp-max") @DefaultValue("3") int resendOtpMax,
            @Name("resend-otp-window") @DefaultValue(FIFTEEN_MINUTE_RATE_WINDOW) Duration resendOtpWindow,
            @Name("verify-otp-max") @DefaultValue("10") int verifyOtpMax,
            @Name("verify-otp-window") @DefaultValue(FIFTEEN_MINUTE_RATE_WINDOW) Duration verifyOtpWindow,
            @Name("peek-max") @DefaultValue("120") int peekMax,
            @Name("peek-window") @DefaultValue(FIFTEEN_MINUTE_RATE_WINDOW) Duration peekWindow,
            @Name("redeem-max") @DefaultValue("30") int redeemMax,
            @Name("redeem-window") @DefaultValue(FIFTEEN_MINUTE_RATE_WINDOW) Duration redeemWindow) {

        /** Validates that no budget is zero or negative, naming the property. */
        public Rate {
            if (registerMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.register-max must be positive");
            }
            if (avatarMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.avatar-max must be positive");
            }
            if (resendOtpMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.resend-otp-max must be positive");
            }
            if (verifyOtpMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.verify-otp-max must be positive");
            }
            if (peekMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.peek-max must be positive");
            }
            if (redeemMax < MIN_POSITIVE) {
                throw new IllegalArgumentException("users.invitations.rate.redeem-max must be positive");
            }
        }
    }
}

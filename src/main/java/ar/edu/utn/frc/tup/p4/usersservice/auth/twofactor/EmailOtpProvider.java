package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Email-delivered second factor: generates a one-time code and delivers it
 * through the outbox-backed notification publisher.
 */
@Component
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public class EmailOtpProvider implements SecondFactorProvider {

    /** Service that owns the OTP lifecycle (generate / verify / TTL). */
    private final OtpService otp;
    /** TTL and other OTP tuning values. */
    private final OtpProperties props;
    /** Outbox-backed publisher used to deliver the e-mail message. */
    private final NotificationEventPublisher mails;

    /**
     * Builds a new provider with the given collaborators.
     *
     * @param incomingOtp   the OTP lifecycle service.
     * @param incomingProps the OTP tuning properties.
     * @param incomingMails the outbox-backed notification publisher.
     */
    public EmailOtpProvider(OtpService incomingOtp, OtpProperties incomingProps,
                            NotificationEventPublisher incomingMails) {
        this.otp = incomingOtp; this.props = incomingProps; this.mails = incomingMails;
    }

    /**
     * Generates a fresh 2FA challenge and enqueues the e-mail containing the code.
     *
     * <p>Safe to extend: callers may override this method to send additional
     * channels (push, SMS) without breaking the contract documented above.
     *
     * @param userId     the user the challenge is being issued for.
     * @param email      the destination address shown to the user.
     * @param firstNames the user's first names, used in the e-mail greeting.
     */
    @Override
    @Transactional
    public void generateChallenge(UUID userId, String email, String firstNames) {
        String code = otp.generate(key(userId), props.twoFactorTtl());
        mails.send(
                EmailType.TWO_FACTOR_CODE,
                userId,
                email,
                Map.of("firstNames", firstNames, "code", code));
    }

    /**
     * Verifies a 2FA code for the given user.
     *
     * <p>Safe to extend: callers may override this method to layer additional
     * checks (rate limiting, fraud signals) without changing the call sites.
     *
     * @param userId the user whose challenge is being verified.
     * @param code   the candidate code typed by the user.
     */
    @Override
    public void verify(UUID userId, String code) {
        otp.verify(key(userId), code);
    }

    private String key(UUID userId) {
        return "2fa:" + userId;
    }
}

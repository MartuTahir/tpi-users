package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Rate limit budgets for the public auth endpoints.
 *
 * @param loginMaxFailures max credential failures before a success clears it
 * @param loginWindow time window for {@code loginMaxFailures}
 * @param resetMaxRequests max password reset attempts allowed in the window
 * @param resetWindow time window for {@code resetMaxRequests}
 * @param twoFactorMaxChallenges max 2FA challenges issued in the window
 * @param twoFactorWindow time window for {@code twoFactorMaxChallenges}
 * @param activationMaxRequests max activation link resends in the window
 * @param activationWindow time window for {@code activationMaxRequests}
 */
// 8 components need 8 @param tags; the 6-line Javadoc cap cannot fit them.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.ratelimit")
public record RateLimitProperties(
        @Name("login-max-failures") int loginMaxFailures,
        @Name("login-window") Duration loginWindow,
        @Name("reset-max-requests") int resetMaxRequests,
        @Name("reset-window") Duration resetWindow,
        @Name("twofactor-max-challenges") int twoFactorMaxChallenges,
        @Name("twofactor-window") Duration twoFactorWindow,
        @Name("activation-max-requests") int activationMaxRequests,
        @Name("activation-window") Duration activationWindow) {

    // DEC-42 - counted by e-mail. The gateway limits by IP; the keys differ,
    // so the two limits cannot be triggered by the same condition.
    //
    // Three separate, NON-interchangeable budgets:
    //   - login-*: credential failures. Cleared after a success.
    //   - reset-*: reset requests. Counts ATTEMPTS, not failures: the
    //     endpoint is public and responds identically whether the account
    //     exists or not, so there is no "success" that could clear it.
    //   - twofactor-*: issued 2FA challenges. Prevents someone who already
    //     has the password from flooding the account owner's inbox.
    //   - activation-*: activation links resent. Same reasoning as reset-*
    //     - it is the other public endpoint that sends mail on demand, and
    //     it counts ATTEMPTS because its response is constant whether or
    //     not the account exists.
}

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorRouter;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With the router in place, a user with TOTP gets no e-mail and answers the
 * login challenge, and every step-up that goes through the users/ boundary,
 * with the app. A user without TOTP is exactly as before.
 */
@Import(SecondFactorRoutingIT.TestClock.class)
class SecondFactorRoutingIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    /** Replaces the system clock for this test class only. */
    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(START);
        }
    }

    @Autowired AuthService auth;
    @Autowired TotpService totp;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired MutableClock clock;
    @Autowired OutboxRepository outbox;
    @Autowired EphemeralTokenService boundary;
    @Autowired SecondFactorProvider injected;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void resetClock() {
        clock.set(START);
    }

    private User newUser() {
        User user = User.create("Ana", "Perez", "route" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private String codeNow(UUID userId) {
        byte[] secret = cipher.decrypt(userId, totps.findByUserIdAndDisabledAtIsNull(userId).orElseThrow().sealed());
        return TotpGenerator.code(secret, TotpGenerator.step(clock.instant()));
    }

    /** Enrols, confirms and moves on a step so the confirming code is behind us. */
    private User userWithTotp() {
        User user = newUser();
        totp.setup(user.getId(), PASSWORD);
        totp.confirm(user.getId(), codeNow(user.getId()));
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        return user;
    }

    private boolean mailQueuedFor(String email) {
        return outbox.findAll().stream().anyMatch(e -> e.getPayload().contains(email));
    }

    @Test
    void everyoneInjectsTheRouter() {
        assertThat(injected).isInstanceOf(SecondFactorRouter.class);
    }

    @Test
    void aUserWithoutTotpStillGetsTheEmailCode() {
        User user = newUser();

        auth.login(user.getEmail(), PASSWORD);

        assertThat(mailQueuedFor(user.getEmail())).isTrue();
    }

    @Test
    void aUserWithTotpGetsNoEmailAndLogsInWithTheApp() {
        User user = userWithTotp();

        var challenge = auth.login(user.getEmail(), PASSWORD);
        var tokens = auth.verifyTwoFactor(challenge.challengeId(), codeNow(user.getId()));

        assertThat(mailQueuedFor(user.getEmail())).isFalse();
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
    }

    @Test
    void theSameAppCodeCannotLogInTwice() {
        User user = userWithTotp();
        String code = codeNow(user.getId());
        var first = auth.login(user.getEmail(), PASSWORD);
        auth.verifyTwoFactor(first.challengeId(), code);

        var second = auth.login(user.getEmail(), PASSWORD);

        assertThatThrownBy(() -> auth.verifyTwoFactor(second.challengeId(), code))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_CODE));
    }

    @Test
    void aWrongAppCodeDoesNotLogIn() {
        User user = userWithTotp();
        var challenge = auth.login(user.getEmail(), PASSWORD);

        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), "000000"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_CODE));
    }

    @Test
    void theUsersBoundaryAcceptsTheAppCodeForAStepUp() {
        User user = userWithTotp();

        boundary.verifySecondFactor(user.getId(), codeNow(user.getId()));

        assertThatThrownBy(() -> boundary.verifySecondFactor(user.getId(), codeNow(user.getId())))
                .as("the same step cannot be used twice")
                .isInstanceOf(ApiException.class);
    }

    @Test
    void theUsersBoundaryStillTakesTheEmailCodeForAUserWithoutTotp() {
        User user = newUser();

        assertThatThrownBy(() -> boundary.verifySecondFactor(user.getId(), "123456"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_CODE));
    }

    @Test
    void aRecoveryShapedTypoDoesNotSpendAnAttemptOfTheEmailCode() {
        User user = newUser();
        var challenge = auth.login(user.getEmail(), PASSWORD);
        String attempts = "2fa:" + user.getId() + ":intentos";

        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), "ABCDE-FGHIJ"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_CODE));
        assertThat(redis.hasKey(attempts)).as("the typo is not an attempt").isFalse();

        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), "000000"))
                .isInstanceOf(ApiException.class);
        assertThat(redis.hasKey(attempts)).as("a wrong six-digit code is").isTrue();
    }
}

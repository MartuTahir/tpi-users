package ar.edu.utn.frc.tup.p4.usersservice.auth.otp;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-33 - one OTP engine for two-factor authentication and email validation. */
class OtpServiceIT extends AbstractIntegrationTest {

    @Autowired OtpService otp;
    @Autowired StringRedisTemplate redis;

    @Test
    void rejects_a_code_that_would_outlive_its_attempt_counter() {
        // A code living longer than the 1h counter would get a fresh budget
        // when the counter expires in Redis, while the same code is still valid.
        assertThatThrownBy(() -> otp.generate("test:7", Duration.ofHours(1).plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(redis.hasKey("test:7")).isFalse();
    }

    @Test
    void generatesSixDigits() {
        assertThat(otp.generate("test:1", Duration.ofMinutes(5))).matches("\\d{6}");
    }

    @Test
    void correctCodeVerifiesAndIsConsumed() {
        String code = otp.generate("test:2", Duration.ofMinutes(5));
        otp.verify("test:2", code);

        assertThatThrownBy(() -> otp.verify("test:2", code))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void wrongCodeAndUnknownKeyReturnTheSameResponse() {
        String code = otp.generate("test:3", Duration.ofMinutes(5));
        String wrongCode = code.equals("000000") ? "000001" : "000000";

        String wrongCodeMessage = capture(() -> otp.verify("test:3", wrongCode));
        String unknownKeyMessage = capture(() -> otp.verify("test:unknown", code));

        assertThat(wrongCodeMessage).isEqualTo(unknownKeyMessage);
    }

    @Test
    void fifthFailureInvalidatesTheCode() {
        String code = otp.generate("test:4", Duration.ofMinutes(30));
        String wrongCode = code.equals("000000") ? "000001" : "000000";

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> otp.verify("test:4", wrongCode))
                    .isInstanceOf(ApiException.class);
        }

        assertThatThrownBy(() -> otp.verify("test:4", code))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void regeneratingAfterTheLimitDoesNotResetTheAttemptBudget() {
        String key = "test:budget:" + UUID.randomUUID();
        String code = otp.generate(key, Duration.ofMinutes(30));
        String wrongCode = code.equals("000000") ? "000001" : "000000";

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> otp.verify(key, wrongCode))
                    .isInstanceOf(ApiException.class);
        }

        String regenerated = otp.generate(key, Duration.ofMinutes(30));
        String anotherWrongCode = regenerated.equals("999999") ? "999998" : "999999";
        assertThatThrownBy(() -> otp.verify(key, anotherWrongCode))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> otp.verify(key, regenerated))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void regeneratingOverwritesThePreviousCode() {
        String previousCode = otp.generate("test:5", Duration.ofMinutes(30));
        String newCode = otp.generate("test:5", Duration.ofMinutes(30));
        while (newCode.equals(previousCode)) {
            newCode = otp.generate("test:5", Duration.ofMinutes(30));
        }

        String currentCode = newCode;
        assertThatThrownBy(() -> otp.verify("test:5", previousCode))
                .isInstanceOf(ApiException.class);
        otp.verify("test:5", currentCode);
    }

    @Test
    void regenerating_after_exhaustion_does_not_restore_the_attempt_budget() {
        String code = otp.generate("test:6", Duration.ofMinutes(30));
        String wrongCode = code.equals("000000") ? "000001" : "000000";

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> otp.verify("test:6", wrongCode))
                    .isInstanceOf(ApiException.class);
        }
        // The attempts counter must survive exhaustion: only the code is deleted.
        assertThat(redis.hasKey("test:6:intentos")).isTrue();

        String newCode = otp.generate("test:6", Duration.ofMinutes(30));

        // The budget was NOT reset: the very next wrong guess exhausts it again
        // instead of getting a fresh set of attempts.
        String secondWrongCode = newCode.equals("000000") ? "000001" : "000000";
        assertThatThrownBy(() -> otp.verify("test:6", secondWrongCode))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> otp.verify("test:6", newCode))
                .isInstanceOf(ApiException.class);
    }

    private String capture(Runnable action) {
        try {
            action.run();
            return "no-error";
        } catch (ApiException exception) {
            return exception.getMessage();
        }
    }
}

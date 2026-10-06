package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * HU #4068 - the login writes a history row off its own thread, against a
 * real MySQL (Testcontainers).
 */
@Import(TestOtpSpy.Config.class)
class LoginHistoryIT extends AbstractIntegrationTest {

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final String PASSWORD = "validpassword1";
    private static final String CLIENT_IP = "203.0.113.7";
    private static final String BROWSER = "Mozilla/5.0 (X11; Linux x86_64) Firefox/130.0";

    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository history;
    @Autowired PasswordEncoder encoder;
    @Autowired AuthService auth;
    @Autowired TestOtpSpy otpSpy;

    private User activeUser(String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    @Test
    void ca1_a_successful_login_leaves_a_row_with_date_ip_and_user_agent() throws Exception {
        User user = activeUser("ca1" + SUF);
        Instant before = Instant.now();

        var challenge = auth.login("ca1" + SUF, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), new ClientContext(CLIENT_IP, BROWSER));

        // The write runs on its own thread: wait for it instead of asserting right away.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId()))
                        .singleElement()
                        .satisfies(row -> {
                            assertThat(row.getIpAddress()).isEqualTo(CLIENT_IP);
                            assertThat(row.getUserAgent()).isEqualTo(BROWSER);
                            assertThat(row.getLoggedInAt()).isAfterOrEqualTo(before.minusSeconds(1));
                            assertThat(row.getCountry()).isNull();
                            assertThat(row.getCity()).isNull();
                        }));
    }

    @Test
    void every_login_adds_its_own_row() throws Exception {
        User user = activeUser("two" + SUF);

        for (int attempt = 0; attempt < 2; attempt++) {
            var challenge = auth.login("two" + SUF, PASSWORD);
            auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(),
                    new ClientContext(CLIENT_IP, BROWSER));
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(2));
    }

    @Test
    void a_failed_second_factor_leaves_no_row() throws Exception {
        User user = activeUser("failed" + SUF);

        var challenge = auth.login("failed" + SUF, PASSWORD);
        assertThatThrownBy(() ->
                auth.verifyTwoFactor(challenge.challengeId(), "000000", new ClientContext(CLIENT_IP, BROWSER)))
                .isInstanceOf(RuntimeException.class);

        Thread.sleep(500);   // give a wrongly queued write the chance to show up
        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).isEmpty();
    }

    @Test
    void a_login_without_a_known_ip_is_not_recorded() throws Exception {
        User user = activeUser("noip" + SUF);

        var challenge = auth.login("noip" + SUF, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode());

        Thread.sleep(500);
        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).isEmpty();
    }
}

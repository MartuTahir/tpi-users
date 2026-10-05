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
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;

import java.io.File;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * HU #4068 - end to end with the real DB-IP database: a login from a public IP
 * stores its country. Runs only where {@code geo-data/dbip-city-lite.mmdb}
 * exists (see {@code scripts/download-geo-db.sh}); the file is not in git.
 */
@EnabledIf("databaseAvailable")
@Import(TestOtpSpy.Config.class)
@TestPropertySource(properties = "app.geo.database-path=geo-data/dbip-city-lite.mmdb")
class LoginHistoryGeoIT extends AbstractIntegrationTest {

    private static final String EMAIL = "geo-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final String PASSWORD = "validpassword1";

    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository history;
    @Autowired PasswordEncoder encoder;
    @Autowired AuthService auth;
    @Autowired TestOtpSpy otpSpy;

    static boolean databaseAvailable() {
        return new File("geo-data/dbip-city-lite.mmdb").isFile();
    }

    @Test
    void a_login_from_a_public_ip_stores_its_country() throws Exception {
        User user = User.create("Ana", "Perez", EMAIL, encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(user);

        var challenge = auth.login(EMAIL, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), new ClientContext("8.8.8.8", "Firefox"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId()))
                        .singleElement()
                        .satisfies(row -> assertThat(row.getCountry()).isEqualTo("US")));
    }
}

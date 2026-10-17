package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateUserProfileDetailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserProfileDetailsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU #4075 - the caller's extended profile, against a real MySQL (Testcontainers).
 * Covers CA1-CA3 and the login hook wired through {@link ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService}.
 */
@Import(TestOtpSpy.Config.class)
class UserProfileDetailsIT extends AbstractIntegrationTest {

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";

    @Autowired UserProfileDetailsService profileDetails;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;
    @Autowired AuthService auth;
    @Autowired TestOtpSpy otpSpy;
    @Autowired JdbcTemplate jdbc;

    private User createActiveUser(String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    @Test
    void ca1_get_defaults_every_field_when_never_set() {
        User user = createActiveUser("get" + SUF);

        var response = profileDetails.get(user.getId());

        assertThat(response.country()).isNull();
        assertThat(response.city()).isNull();
        assertThat(response.timeZone()).isNull();
        assertThat(response.emailVisibleToCourse()).isFalse();
        assertThat(response.firstAccessAt()).isNull();
        assertThat(response.lastAccessAt()).isNull();
    }

    @Test
    void ca2_update_persists_and_a_later_get_reflects_it() {
        User user = createActiveUser("update" + SUF);

        profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest("AR", "Córdoba", "America/Argentina/Cordoba",
                        "Backend student, UTN FRC.", true, null, null));
        var response = profileDetails.get(user.getId());

        assertThat(response.country()).isEqualTo("AR");
        assertThat(response.city()).isEqualTo("Córdoba");
        assertThat(response.timeZone()).isEqualTo("America/Argentina/Cordoba");
        assertThat(response.description()).isEqualTo("Backend student, UTN FRC.");
        assertThat(response.emailVisibleToCourse()).isTrue();
    }

    @Test
    void ca3_an_invalid_country_is_rejected_and_nothing_is_persisted() {
        User user = createActiveUser("badcountry" + SUF);

        assertThatThrownBy(() -> profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest("ZZ", null, null, null, null, null, null)))
                .isInstanceOf(ApiException.class);

        assertThat(profileDetails.get(user.getId()).country()).isNull();
    }

    @Test
    void ca3_an_invalid_time_zone_is_rejected_and_nothing_is_persisted() {
        User user = createActiveUser("badtz" + SUF);

        assertThatThrownBy(() -> profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest(null, null, "Argentina/Invalido", null, null, null, null)))
                .isInstanceOf(ApiException.class);

        assertThat(profileDetails.get(user.getId()).timeZone()).isNull();
    }

    @Test
    void a_blank_description_clears_it_and_the_rest_of_the_profile_is_kept() {
        User user = createActiveUser("clear" + SUF);
        profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest("AR", "Córdoba", null, "Bio original.", null, null, null));

        profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest(null, null, null, "   ", null, null, null));
        var response = profileDetails.get(user.getId());

        assertThat(response.description()).isNull();
        assertThat(response.country()).isEqualTo("AR");
        assertThat(response.city()).isEqualTo("Córdoba");
    }

    @Test
    void html_in_the_description_is_rejected_and_the_previous_one_survives() {
        User user = createActiveUser("html" + SUF);
        profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest(null, null, null, "Bio original.", null, null, null));

        assertThatThrownBy(() -> profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest(null, null, null, "<b>hola</b>", null, null, null)))
                .isInstanceOf(ApiException.class);

        assertThat(profileDetails.get(user.getId()).description()).isEqualTo("Bio original.");
    }

    @Test
    void a_real_login_records_first_and_last_access() throws Exception {
        User user = createActiveUser("login1" + SUF);

        var challenge = auth.login("login1" + SUF, "validpassword1");
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode());

        var response = profileDetails.get(user.getId());
        assertThat(response.firstAccessAt()).isNotNull();
        assertThat(response.lastAccessAt()).isEqualTo(response.firstAccessAt());
    }

    @Test
    void a_second_login_moves_last_access_but_keeps_first_access() throws Exception {
        User user = createActiveUser("login2" + SUF);

        var challenge1 = auth.login("login2" + SUF, "validpassword1");
        auth.verifyTwoFactor(challenge1.challengeId(), otpSpy.lastCode());
        Instant firstAccess = profileDetails.get(user.getId()).firstAccessAt();

        Thread.sleep(10);   // MySQL DATETIME(6) has microsecond precision; guarantee a different instant
        var challenge2 = auth.login("login2" + SUF, "validpassword1");
        auth.verifyTwoFactor(challenge2.challengeId(), otpSpy.lastCode());

        var response = profileDetails.get(user.getId());
        assertThat(response.firstAccessAt()).isEqualTo(firstAccess);
        assertThat(response.lastAccessAt()).isAfter(firstAccess);
    }

    @Test
    void workplace_and_social_links_are_saved_and_archived_in_the_audit_row_on_update() {
        User user = createActiveUser("links" + SUF);
        profileDetails.update(user.getId(), new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                "Mercado Libre", List.of("https://github.com/ana", "https://ana.dev")));

        profileDetails.update(user.getId(), new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                "Globant", List.of("https://linkedin.com/in/ana-gomez")));

        var response = profileDetails.get(user.getId());
        assertThat(response.workplace()).isEqualTo("Globant");
        assertThat(response.socialLinks()).containsExactly("https://linkedin.com/in/ana-gomez");
        var archived = jdbc.queryForMap("SELECT a.workplace, a.social_links FROM user_profile_details_audit a "
                + "JOIN user_profile_details d ON d.id = a.id WHERE d.user_id = ? ORDER BY a.version DESC LIMIT 1",
                user.getId().toString());
        assertThat(archived.get("workplace")).isEqualTo("Mercado Libre");
        assertThat((String) archived.get("social_links"))
                .contains("https://github.com/ana").contains("https://ana.dev");
    }

    @Test
    void omitting_social_links_keeps_the_stored_ones() {
        User user = createActiveUser("keeplinks" + SUF);
        profileDetails.update(user.getId(), new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                null, List.of("https://github.com/ana")));

        profileDetails.update(user.getId(),
                new UpdateUserProfileDetailsRequest(null, "Córdoba", null, null, null, null, null));

        assertThat(profileDetails.get(user.getId()).socialLinks()).containsExactly("https://github.com/ana");
    }
}

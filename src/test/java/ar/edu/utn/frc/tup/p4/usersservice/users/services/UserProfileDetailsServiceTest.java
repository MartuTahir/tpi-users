package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateUserProfileDetailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** HU #4075 - the caller's own extended profile, unit-tested against mocked repositories. */
class UserProfileDetailsServiceTest {

    UserProfileDetailsRepository details = mock(UserProfileDetailsRepository.class);
    UserRepository users = mock(UserRepository.class);
    UserProfileDetailsService service = new UserProfileDetailsService(details, users);

    private User activeUser() {
        User u = User.create("Ana", "Perez", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return u;
    }

    @Test
    void get_defaults_every_field_when_the_row_never_existed() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.get(userId);

        assertThat(response.country()).isNull();
        assertThat(response.city()).isNull();
        assertThat(response.timeZone()).isNull();
        assertThat(response.emailVisibleToCourse()).isFalse();
        assertThat(response.workplace()).isNull();
        assertThat(response.socialLinks()).isEmpty();
        assertThat(response.firstAccessAt()).isNull();
        assertThat(response.lastAccessAt()).isNull();
    }

    @Test
    void update_creates_the_row_on_first_use_and_saves_the_valid_fields() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest("ar", "Córdoba", "America/Argentina/Cordoba",
                        "Backend student, UTN FRC.", true, null, null));

        assertThat(response.country()).isEqualTo("AR");
        assertThat(response.city()).isEqualTo("Córdoba");
        assertThat(response.timeZone()).isEqualTo("America/Argentina/Cordoba");
        assertThat(response.description()).isEqualTo("Backend student, UTN FRC.");
        assertThat(response.emailVisibleToCourse()).isTrue();
        verify(details).save(any(UserProfileDetails.class));
    }

    @Test
    void update_leaves_unset_fields_as_they_are() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        UserProfileDetails existing = UserProfileDetails.create(userId);
        existing.updateDetails("AR", "Córdoba", null, "Bio original.", null, null, null);
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(existing));

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, "America/Argentina/Cordoba", null, null, null, null));

        assertThat(response.country()).isEqualTo("AR");
        assertThat(response.city()).isEqualTo("Córdoba");
        assertThat(response.timeZone()).isEqualTo("America/Argentina/Cordoba");
        assertThat(response.description()).isEqualTo("Bio original.");
    }

    @Test
    void update_rejects_an_invalid_country_without_persisting_anything() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId,
                new UpdateUserProfileDetailsRequest("ZZ", null, null, null, null, null, null)))
                .isInstanceOf(ApiException.class);

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_rejects_an_invalid_time_zone_without_persisting_anything() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, "Argentina/Invalido", null, null, null, null)))
                .isInstanceOf(ApiException.class);

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_trims_and_collapses_whitespace_in_city_and_description() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, "  San   Francisco ", null,
                        "  Backend \n  student.  ", null, null, null));

        assertThat(response.city()).isEqualTo("San Francisco");
        assertThat(response.description()).isEqualTo("Backend student.");
    }

    @Test
    void update_clears_the_description_when_it_is_sent_blank() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        UserProfileDetails existing = UserProfileDetails.create(userId);
        existing.updateDetails(null, "Córdoba", null, "Bio original.", null, null, null);
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(existing));

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null, "   ", null, null, null));

        assertThat(response.description()).isNull();
        assertThat(response.city()).isEqualTo("Córdoba");
    }

    @Test
    void update_rejects_html_in_the_description_and_keeps_the_previous_value() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        UserProfileDetails existing = UserProfileDetails.create(userId);
        existing.updateDetails(null, null, null, "Bio original.", null, null, null);
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null,
                        "Hi <script>alert(1)</script>", null, null, null)))
                .isInstanceOf(ApiException.class);

        assertThat(existing.getDescription()).isEqualTo("Bio original.");
        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_rejects_an_unterminated_tag() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null,
                        "<img src=x onerror=alert(1)", null, null, null)))
                .isInstanceOf(ApiException.class);

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_measures_the_length_after_collapsing_whitespace() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());
        String fits = "a".repeat(100) + " ".repeat(30) + "b".repeat(100) + " ".repeat(30) + "c".repeat(45);

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null, fits, null, null, null));

        assertThat(fits.length()).isGreaterThan(UserProfileDetails.DESCRIPTION_MAX_LENGTH);
        assertThat(response.description()).hasSize(247);
    }

    @Test
    void update_rejects_a_description_that_is_too_long_even_after_normalizing() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null,
                        "a".repeat(UserProfileDetails.DESCRIPTION_MAX_LENGTH + 1), null, null, null)))
                .isInstanceOf(ApiException.class);

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_accepts_angle_brackets_that_are_not_a_tag() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null, "I <3 Java, 1 < 2 > 0", null, null, null));

        assertThat(response.description()).isEqualTo("I <3 Java, 1 < 2 > 0");
    }

    @Test
    void update_saves_a_workplace_and_turns_a_bare_address_into_https() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                "  Mercado   Libre ", List.of("linkedin.com/in/ana", "https://github.com/ana")));

        assertThat(response.workplace()).isEqualTo("Mercado Libre");
        assertThat(response.socialLinks()).containsExactly(
                "https://linkedin.com/in/ana", "https://github.com/ana");
    }

    @Test
    void update_clears_social_links_when_the_list_is_empty_and_keeps_the_workplace() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        UserProfileDetails existing = UserProfileDetails.create(userId);
        existing.updateDetails(null, null, null, null, null, "Mercado Libre",
                List.of("https://github.com/ana"));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(existing));

        var response = service.update(userId,
                new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of()));

        assertThat(response.workplace()).isEqualTo("Mercado Libre");
        assertThat(response.socialLinks()).isEmpty();
    }

    @Test
    void update_keeps_a_page_of_a_known_network_that_is_not_a_profile_as_the_website() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://github.com/ana/repo")));

        assertThat(response.socialLinks()).containsExactly("https://github.com/ana/repo");
    }

    @Test
    void update_keeps_a_subdomain_of_github_as_a_website() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                null, List.of("https://gist.github.com/ana/abc")));

        assertThat(response.socialLinks()).containsExactly(
                "https://gist.github.com/ana/abc");
    }

    @Test
    void update_lets_the_website_repeat_a_profile_of_another_slot() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://github.com/Ana", "HTTPS://GitHub.com/Ana")));

        assertThat(response.socialLinks()).containsExactly("https://github.com/Ana", "https://github.com/Ana");
    }

    @Test
    void update_rejects_a_second_website_or_a_second_profile_of_the_same_network() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://ana.dev", "https://bob.dev"))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("one link per network");
        assertThatThrownBy(() -> service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://github.com/ana", "https://github.com/bob", "https://github.com/eve"))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("one link per network");

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_treats_host_and_port_as_an_address_without_scheme() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("example.com:8080/me")));

        assertThat(response.socialLinks()).containsExactly("https://example.com:8080/me");
    }

    @Test
    void update_rejects_an_address_with_credentials() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://github.com@evil.example/x"))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("credentials");
        assertThatThrownBy(() -> service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null, null, List.of("https://user:pw@site.com"))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("credentials");

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void update_ignores_blank_entries_before_counting_the_limit() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                null, List.of("", "", "https://github.com/a", "", "")));

        assertThat(response.socialLinks()).containsExactly("https://github.com/a");
    }

    @Test
    void update_accepts_a_website_on_any_domain() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        var response = service.update(userId, new UpdateUserProfileDetailsRequest(null, null, null, null, null,
                null, List.of("https://www.linkedin.com/in/ana-gomez/",
                        "ana.dev/proyectos", "https://instagram.com/ana")));

        assertThat(response.socialLinks()).containsExactly(
                "https://www.linkedin.com/in/ana-gomez/",
                "https://ana.dev/proyectos",
                "https://instagram.com/ana");
    }

    @Test
    void update_rejects_a_social_link_that_is_not_http() {
        UUID userId = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(activeUser()));

        assertThatThrownBy(() -> service.update(userId, new UpdateUserProfileDetailsRequest(
                null, null, null, null, null, null, List.of("javascript:alert(1)"))))
                .isInstanceOf(ApiException.class);

        verify(details, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void record_access_sets_first_access_only_once_and_always_moves_last_access() {
        UUID userId = UUID.randomUUID();
        UserProfileDetails existing = UserProfileDetails.create(userId);
        existing.recordAccess();
        var firstAccess = existing.getFirstAccessAt();
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(existing));

        service.recordAccess(userId);

        assertThat(existing.getFirstAccessAt()).isEqualTo(firstAccess);
        assertThat(existing.getLastAccessAt()).isAfterOrEqualTo(firstAccess);
    }

    @Test
    void record_access_creates_the_row_on_the_users_first_login() {
        UUID userId = UUID.randomUUID();
        when(details.findByUserIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        service.recordAccess(userId);

        verify(details).save(any(UserProfileDetails.class));
    }
}

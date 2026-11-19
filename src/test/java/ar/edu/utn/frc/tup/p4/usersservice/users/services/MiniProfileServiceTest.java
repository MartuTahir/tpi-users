package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PublicRefProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.UserProfileDetailsFixtures;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit coverage for the deliberately minimal public profile mapping. */
class MiniProfileServiceTest {

    private static final UUID TUP_ORG = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final UserRepository users = mock(UserRepository.class);
    private final UserProfileDetailsRepository details = mock(UserProfileDetailsRepository.class);
    private final ProfileImageStorage images = mock(ProfileImageStorage.class);
    private final PublicRefCodec publicRefs = new PublicRefCodec(
            new PublicRefProperties("AAECAwQFBgcICQoLDA0ODw=="), new TotpProperties(null, "UTN", 1));
    private final MiniProfileService service = new MiniProfileService(users, details, images, publicRefs);

    @Test
    void maps_every_public_field_and_presigns_both_images() {
        User user = activeUser();
        user.mirrorGithubUsername("ana-dev");
        String avatar = "avatars/" + user.getId() + "/a.png";
        String banner = "banners/" + user.getId() + "/b.webp";
        user.changeAvatar(avatar);
        user.changeBanner(banner);
        UserProfileDetails profile = UserProfileDetailsFixtures.complete(user.getId());
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(user.getOrganizationId(), user.getId()))
                .thenReturn(Optional.of(user));
        when(details.findByUserIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(profile));
        when(images.readUrl(avatar)).thenReturn("https://storage/avatar");
        when(images.readUrl(banner)).thenReturn("https://storage/banner");

        MiniProfileResponse result = service.find(user.getId());

        assertThat(result).isEqualTo(new MiniProfileResponse(user.getId().toString(), publicRefs.encode(user.getId()), "Ana", "Perez",
                "ana-dev", "https://storage/avatar", "https://storage/banner",
                "Backend and coffee", "AR", "Cordoba", "America/Argentina/Cordoba", "Techforb",
                List.of("https://www.linkedin.com/in/anaperez", "https://github.com/anaperez")));
        verify(images).readUrl(avatar);
        verify(images).readUrl(banner);
    }

    @Test
    void returns_null_optional_fields_when_the_account_has_no_profile_details_or_images() {
        User user = activeUser();
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(user.getOrganizationId(), user.getId()))
                .thenReturn(Optional.of(user));
        when(details.findByUserIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.empty());

        MiniProfileResponse result = service.find(user.getId());

        assertThat(result.githubUsername()).isNull();
        assertThat(result.avatarUrl()).isNull();
        assertThat(result.bannerUrl()).isNull();
        assertThat(result.description()).isNull();
        assertThat(result.country()).isNull();
        assertThat(result.city()).isNull();
        assertThat(result.timeZone()).isNull();
        assertThat(result.workplace()).isNull();
        assertThat(result.socialLinks()).isEmpty();
        verify(images, org.mockito.Mockito.times(2)).readUrl(null);
    }

    @Test
    void a_partially_filled_profile_keeps_the_unset_fields_null() {
        User user = activeUser();
        UserProfileDetails profile = UserProfileDetails.create(user.getId());
        profile.updateDetails(null, "Cordoba", null, null, null, null, List.of("https://example.org"));
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(user.getOrganizationId(), user.getId()))
                .thenReturn(Optional.of(user));
        when(details.findByUserIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(profile));

        MiniProfileResponse result = service.find(user.getId());

        assertThat(result.city()).isEqualTo("Cordoba");
        assertThat(result.country()).isNull();
        assertThat(result.timeZone()).isNull();
        assertThat(result.workplace()).isNull();
        assertThat(result.socialLinks()).containsExactly("https://example.org");
    }

    @Test
    void storage_url_failure_is_represented_by_null_urls_without_exposing_internal_references() {
        User user = activeUser();
        user.changeAvatar("avatars/a.png");
        user.changeBanner("banners/b.png");
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(user.getOrganizationId(), user.getId()))
                .thenReturn(Optional.of(user));
        when(details.findByUserIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.empty());

        MiniProfileResponse result = service.find(user.getId());

        assertThat(result.avatarUrl()).isNull();
        assertThat(result.bannerUrl()).isNull();
    }

    @Test
    void missing_deleted_and_non_active_accounts_share_the_same_not_found_error() {
        UUID missing = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(missing)).thenReturn(Optional.empty());
        assertNotFound(missing);

        for (AccountStatus status : new AccountStatus[] {
            AccountStatus.PENDING_COURSE, AccountStatus.PENDING_EMAIL, AccountStatus.DEACTIVATED}) {
            User user = User.create("Ana", "Perez", UUID.randomUUID() + "@utn.edu.ar",
                    "hash", Role.STUDENT, "v1");
            user.forceStatusForTest(status);
            when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
            assertNotFound(user.getId());
        }
    }

    @Test
    void find_all_returns_distinct_active_profiles_in_request_order_with_presigned_avatars() {
        User withAvatar = activeUser();
        withAvatar.mirrorGithubUsername("ana-dev");
        String avatarRef = "avatars/" + withAvatar.getId() + "/a.png";
        withAvatar.changeAvatar(avatarRef);
        User withoutAvatar = activeUser();
        User pending = activeUser();
        pending.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        UUID deleted = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        List<UUID> ids = List.of(pending.getId(), withAvatar.getId(), missing, withAvatar.getId(),
                withoutAvatar.getId(), deleted);
        when(users.findByOrganizationIdAndIdInAndDeletedAtIsNull(eq(TUP_ORG), anyCollection()))
                .thenReturn(List.of(withAvatar, pending, withoutAvatar));
        when(images.readUrl(avatarRef)).thenReturn("https://storage/avatar");

        List<MiniProfileByIdResponse> result = service.findAll(ids, TUP_ORG);

        assertThat(result).containsExactly(
                MiniProfileByIdResponse.notFound(pending.getId().toString()),
                MiniProfileByIdResponse.found(withAvatar.getId().toString(), "Ana", "Perez", "ana-dev",
                        "https://storage/avatar"),
                MiniProfileByIdResponse.notFound(missing.toString()),
                MiniProfileByIdResponse.found(withoutAvatar.getId().toString(), "Ana", "Perez", null, null),
                MiniProfileByIdResponse.notFound(deleted.toString()));
        verify(users, times(1)).findByOrganizationIdAndIdInAndDeletedAtIsNull(TUP_ORG, new LinkedHashSet<>(ids));
        verify(images).readUrl(avatarRef);
        verify(images).readUrl(null);
    }

    private User activeUser() {
        User user = User.create("Ana", "Perez", UUID.randomUUID() + "@utn.edu.ar",
                "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return user;
    }

    private void assertNotFound(UUID id) {
        assertThatThrownBy(() -> service.find(id))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getStatus().value()).isEqualTo(404);
                    assertThat(error.getType()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND);
                });
    }
}

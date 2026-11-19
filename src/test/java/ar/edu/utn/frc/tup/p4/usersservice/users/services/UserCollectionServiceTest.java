package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.PublicRefProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.LinkedMultiValueMap;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Unit coverage for the directory rows of the paged user collection. */
class UserCollectionServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final ProfileImageStorage images = mock(ProfileImageStorage.class);
    private final EffectivePermissionService effectivePermissions = mock(EffectivePermissionService.class);
    private final ActorPermissions permissions = new ActorPermissions(effectivePermissions);
    private final PublicRefCodec publicRefs = new PublicRefCodec(
            new PublicRefProperties("AAECAwQFBgcICQoLDA0ODw=="), new TotpProperties(null, "UTN", 1));
    private final UserCollectionService service = new UserCollectionService(
            users, new PaginationProperties(20, 100), permissions, publicRefs, images);

    @Test
    void rows_carry_a_presigned_avatar_url_only_for_accounts_with_an_avatar() {
        User admin = User.create("Ada", "Admin", UUID.randomUUID() + "@utn.edu.ar", "hash", Role.ADMIN, "v1");
        when(effectivePermissions.snapshot(admin.getId())).thenReturn(Optional.of(
                new EffectivePermissionService.Snapshot(admin.getId(), null, 1,
                        Set.of(UsersPermissions.USERS_READ, UsersPermissions.USERS_CREATE))));
        User withAvatar = activeUser();
        String avatarRef = "avatars/" + withAvatar.getId() + "/a.png";
        withAvatar.changeAvatar(avatarRef);
        User withoutAvatar = activeUser();
        when(users.findByIdAndDeletedAtIsNull(admin.getId())).thenReturn(Optional.of(admin));
        when(users.count(any(Specification.class))).thenReturn(2L);
        when(users.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(withAvatar, withoutAvatar)));
        when(images.readUrl(avatarRef)).thenReturn("https://storage/avatar");

        CollectionPageResponse<UserListItemResponse> page =
                service.list(admin.getId(), new LinkedMultiValueMap<>());

        assertThat(page.content()).extracting(UserListItemResponse::avatarUrl)
                .containsExactly("https://storage/avatar", null);
    }

    private User activeUser() {
        User user = User.create("Ana", "Perez", UUID.randomUUID() + "@utn.edu.ar",
                "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return user;
    }
}

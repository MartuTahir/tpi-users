package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActorPermissionsDirectoryTest {

    private final UUID actor = UUID.randomUUID();
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final ActorPermissions permissions = new ActorPermissions(effective);

    private void holds(String... codes) {
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actor, UUID.randomUUID(), 1, Set.of(codes))));
    }

    @Test
    void requireAnyAcceptsEitherReadPermission() {
        holds(UsersPermissions.DIRECTORY_READ);
        assertThatCode(() -> permissions.requireAny(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).doesNotThrowAnyException();
        holds(UsersPermissions.USERS_READ);
        assertThatCode(() -> permissions.requireAny(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).doesNotThrowAnyException();
    }

    @Test
    void requireAnyDeniesWithoutEitherPermission() {
        holds(UsersPermissions.USERS_WRITE);
        assertThatThrownBy(() -> permissions.requireAny(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).isInstanceOf(ApiException.class);
        when(effective.snapshot(actor)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> permissions.requireAny(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).isInstanceOf(ApiException.class);
    }

    @Test
    void requireAnySnapshotReturnsTheScopeOfTheAcceptedPermission() {
        holds(UsersPermissions.DIRECTORY_READ);
        assertThat(permissions.requireAnySnapshot(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ).permissions()).containsExactly(UsersPermissions.DIRECTORY_READ);
        holds(UsersPermissions.USERS_WRITE);
        assertThatThrownBy(() -> permissions.requireAnySnapshot(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).isInstanceOf(ApiException.class);
        when(effective.snapshot(actor)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> permissions.requireAnySnapshot(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ)).isInstanceOf(ApiException.class);
    }

    @Test
    void onlyTheFullAccountReaderSeesEveryRole() {
        holds(UsersPermissions.DIRECTORY_READ);
        assertThat(permissions.readsEveryRole(actor)).isFalse();
        holds(UsersPermissions.DIRECTORY_READ, UsersPermissions.USERS_CREATE);
        assertThat(permissions.readsEveryRole(actor)).isFalse();
        holds(UsersPermissions.USERS_READ);
        assertThat(permissions.readsEveryRole(actor)).isFalse();
        holds(UsersPermissions.USERS_READ, UsersPermissions.USERS_CREATE);
        assertThat(permissions.readsEveryRole(actor)).isTrue();
    }
}

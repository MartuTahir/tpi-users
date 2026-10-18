package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UsersAuthorizationTest {

    private static final String USER_READ = UsersPermissions.USERS_READ;

    @Test
    void offUsesTheSameRoleAuthoritiesAsThePreviousAnnotations() {
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        UsersAuthorization authorization = new UsersAuthorization(effective, "off");

        assertThat(authorization.allowed(person(UUID.randomUUID(), "ROLE_ADMIN"), USER_READ, "ADMIN", "GESTOR"))
                .isTrue();
        assertThat(authorization.allowed(person(UUID.randomUUID(), "ROLE_STUDENT"), USER_READ, "ADMIN", "GESTOR"))
                .isFalse();
        verifyNoInteractions(effective);
    }

    @Test
    void onUsesTheEffectivePermissionsEvenWhenTheRoleIsNotInTheLegacySet() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                userId, UUID.randomUUID(), 1, Set.of(USER_READ))));
        UsersAuthorization authorization = new UsersAuthorization(effective, "on");

        assertThat(authorization.allowed(person(userId, "ROLE_STUDENT"), USER_READ, "ADMIN", "GESTOR")).isTrue();
    }

    @Test
    void onHonorsDenialsEvenWhenTheLegacyRoleWouldHaveBeenAllowed() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                userId, UUID.randomUUID(), 1, Set.of())));
        UsersAuthorization authorization = new UsersAuthorization(effective, "on");

        assertThat(authorization.allowed(person(userId, "ROLE_ADMIN"), USER_READ, "ADMIN")).isFalse();
    }

    @Test
    void onFailsClosedWhenTheAccountHasNoEffectiveSnapshot() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.empty());
        UsersAuthorization authorization = new UsersAuthorization(effective, "on");

        assertThat(authorization.allowed(person(userId, "ROLE_ADMIN"), USER_READ, "ADMIN")).isFalse();
    }

    @Test
    void unsupportedModeFailsDuringConstruction() {
        assertThatThrownBy(() -> new UsersAuthorization(mock(EffectivePermissionService.class), "shadow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("authz.mode");
    }

    private static Authentication person(UUID userId, String authority) {
        return UsernamePasswordAuthenticationToken.authenticated(
                new GatewayPrincipal("user", userId, null), null,
                List.of(new SimpleGrantedAuthority(authority)));
    }
}

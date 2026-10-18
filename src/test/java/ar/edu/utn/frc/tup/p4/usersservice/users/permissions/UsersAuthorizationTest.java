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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UsersAuthorizationTest {

    private static final String USER_READ = UsersPermissions.USERS_READ;

    @Test
    void effectiveGrantAllowsAnAccountRegardlessOfItsRoleAuthority() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                userId, UUID.randomUUID(), 1, Set.of(USER_READ))));

        assertThat(new UsersAuthorization(effective).allowed(person(userId, "ROLE_STUDENT"), USER_READ)).isTrue();
    }

    @Test
    void missingPermissionDeniesAnAccountRegardlessOfItsRoleAuthority() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                userId, UUID.randomUUID(), 1, Set.of())));

        assertThat(new UsersAuthorization(effective).allowed(person(userId, "ROLE_ADMIN"), USER_READ)).isFalse();
    }

    @Test
    void missingSnapshotFailsClosed() {
        UUID userId = UUID.randomUUID();
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(userId)).thenReturn(Optional.empty());

        assertThat(new UsersAuthorization(effective).allowed(person(userId, "ROLE_ADMIN"), USER_READ)).isFalse();
    }

    @Test
    void servicePrincipalsCannotUsePersonPermissions() {
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        Authentication service = UsernamePasswordAuthenticationToken.authenticated(
                new GatewayPrincipal("service", UUID.randomUUID(), null), null, List.of());

        assertThat(new UsersAuthorization(effective).allowed(service, USER_READ)).isFalse();
        verifyNoInteractions(effective);
    }

    private static Authentication person(UUID userId, String authority) {
        return UsernamePasswordAuthenticationToken.authenticated(
                new GatewayPrincipal("user", userId, null), null,
                List.of(new SimpleGrantedAuthority(authority)));
    }
}

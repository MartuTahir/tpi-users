package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The platform-only check answers from the caller's effective permissions and organization, never from
 * the role headers, so an organization ADMIN is denied whatever {@code authz.mode} the deployment runs.
 */
class PlatformPermissionCheckTest {

    private static final String LEGAL_WRITE = "users.legal-terms.write";

    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final PlatformPermissionCheck check = new PlatformPermissionCheck(permissions);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void letsThroughAPlatformPersonHoldingThePermission() {
        UUID caller = signIn("user");
        when(permissions.snapshot(caller)).thenReturn(Optional.of(
                new EffectivePermissionService.Snapshot(caller, null, 1, Set.of(LEGAL_WRITE))));

        assertThat(check.require(LEGAL_WRITE)).isEqualTo(caller);
    }

    @Test
    void deniesAPlatformPersonWithoutThePermission() {
        UUID caller = signIn("user");
        when(permissions.snapshot(caller)).thenReturn(Optional.of(
                new EffectivePermissionService.Snapshot(caller, null, 1, Set.of("users.legal-terms.read"))));

        assertThatThrownBy(() -> check.require(LEGAL_WRITE)).isInstanceOf(ApiException.class);
    }

    @Test
    void deniesAnOrganizationAccountEvenWhenItHoldsThePermission() {
        UUID caller = signIn("user");
        when(permissions.snapshot(caller)).thenReturn(Optional.of(
                new EffectivePermissionService.Snapshot(caller, UUID.randomUUID(), 1, Set.of(LEGAL_WRITE))));

        assertThatThrownBy(() -> check.require(LEGAL_WRITE)).isInstanceOf(ApiException.class);
    }

    @Test
    void deniesAnAccountWhosePermissionsCannotBeRead() {
        UUID caller = signIn("user");
        when(permissions.snapshot(caller)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> check.require(LEGAL_WRITE)).isInstanceOf(ApiException.class);
    }

    @Test
    void deniesAServiceWithoutReadingAnyPermission() {
        signIn("service");

        assertThatThrownBy(() -> check.require(LEGAL_WRITE)).isInstanceOf(ApiException.class);
        verifyNoInteractions(permissions);
    }

    @Test
    void deniesARequestWithoutAnIdentity() {
        assertThatThrownBy(() -> check.require(LEGAL_WRITE)).isInstanceOf(ApiException.class);
        verifyNoInteractions(permissions);
    }

    private static UUID signIn(String principalType) {
        UUID id = UUID.randomUUID();
        GatewayPrincipal principal = new GatewayPrincipal(principalType, id, null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        return id;
    }
}

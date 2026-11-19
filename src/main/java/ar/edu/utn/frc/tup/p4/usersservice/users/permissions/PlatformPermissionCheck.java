package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Lets through only a platform person (no organization) holding a code.
 * It reads effective permissions, never the role headers, so the answer
 * is the same whatever {@code authz.mode} runs: an organization ADMIN
 * never reaches a platform-only endpoint, not even with {@code off}.
 */
@Component
public class PlatformPermissionCheck {

    /** Source of the caller's effective permissions and organization. */
    private final EffectivePermissionService permissions;

    /**
     * @param effectivePermissionService the caller's effective permissions
     */
    public PlatformPermissionCheck(EffectivePermissionService effectivePermissionService) {
        this.permissions = effectivePermissionService;
    }

    /**
     * Requires the caller to be a platform person holding the code.
     *
     * @param permission the permission code the caller must hold
     * @return the caller's account id
     * @throws ApiException access denied for anyone else
     */
    public UUID require(String permission) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        EffectivePermissionService.Snapshot caller = permissions.snapshot(principal.id())
                .orElseThrow(ApiException::accessDenied);
        if (caller.organizationId() != null || !caller.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }
}

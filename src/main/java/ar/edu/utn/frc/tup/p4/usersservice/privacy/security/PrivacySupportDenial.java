package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import org.springframework.stereotype.Component;

/**
 * The privacy admin surface reads effective permissions, never the role
 * headers, so the answer is the same whatever {@code authz.mode} runs:
 *
 * <ul>
 *   <li>an organization endpoint needs an organization account whose
 *       organization is the one of the call (a forged header does not widen
 *       the scope) holding the permission;</li>
 *   <li>a platform endpoint needs a platform account holding the permission;</li>
 *   <li>a platform support session (a platform account carrying an
 *       organization) is denied everywhere: support sees no identity and no
 *       export.</li>
 * </ul>
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public class PrivacySupportDenial {

    /** Effective permissions of the caller. */
    private final EffectivePermissionService permissions;

    /** @param permissionService effective permissions of the caller */
    public PrivacySupportDenial(EffectivePermissionService permissionService) {
        this.permissions = permissionService;
    }

    /**
     * @param principal    the authenticated caller
     * @param permission   the permission the endpoint requires
     * @param platformPath whether the endpoint is under the platform namespace
     */
    public void require(GatewayPrincipal principal, String permission, boolean platformPath) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        EffectivePermissionService.Snapshot caller = permissions.snapshot(principal.id())
                .orElseThrow(ApiException::accessDenied);
        boolean placed = platformPath
                ? caller.organizationId() == null && principal.organizationId() == null
                : caller.organizationId() != null
                        && caller.organizationId().equals(principal.organizationId());
        if (!placed || !caller.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
    }

    /**
     * Kept for the controllers that want to refuse a support session explicitly.
     *
     * @param principal the authenticated caller
     */
    public void requireNoSupportSession(GatewayPrincipal principal) {
        if (principal.organizationId() != null && permissions.snapshot(principal.id())
                .map(snapshot -> snapshot.organizationId() == null).orElse(false)) {
            throw ApiException.accessDenied();
        }
    }
}

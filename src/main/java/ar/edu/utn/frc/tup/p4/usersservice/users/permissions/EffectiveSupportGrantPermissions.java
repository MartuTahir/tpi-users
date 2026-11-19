package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantPermissionChecker;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Lets the support-grant use cases ask the effective permissions: managing
 * grants needs {@code platform.support.write} and using one needs
 * {@code platform.support.access}. It replaces the deny-all default.
 */
@Component
@Primary
public class EffectiveSupportGrantPermissions implements SupportGrantPermissionChecker {

    /** The one calculation of what an account may do. */
    private final EffectivePermissionService effective;

    /**
     * Creates the adapter.
     *
     * @param effectiveService the one calculation of what an account may do
     */
    public EffectiveSupportGrantPermissions(EffectivePermissionService effectiveService) {
        this.effective = effectiveService;
    }

    /**
     * Requires {@code platform.support.write}.
     *
     * @param platformActorId the platform account that manages grants
     */
    @Override
    public final void requireManage(UUID platformActorId) {
        require(platformActorId, UsersPermissions.PLATFORM_SUPPORT_WRITE);
    }

    /**
     * Requires {@code platform.support.access}.
     *
     * @param platformActorId the platform account that uses the grant
     * @param organizationId the organization the grant is for
     */
    @Override
    public final void requireUse(UUID platformActorId, UUID organizationId) {
        require(platformActorId, UsersPermissions.PLATFORM_SUPPORT_ACCESS);
    }

    private void require(UUID actorId, String permission) {
        boolean allowed = effective.snapshot(actorId)
                .map(snapshot -> snapshot.permissions().contains(permission)).orElse(false);
        if (!allowed) {
            throw ApiException.accessDenied();
        }
    }
}

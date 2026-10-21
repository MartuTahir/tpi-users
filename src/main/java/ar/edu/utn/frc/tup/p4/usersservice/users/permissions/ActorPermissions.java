package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * What the acting person may do, read from the effective permissions on every call.
 * Services use it instead of looking at the role label, so a granted or denied
 * permission changes their behaviour exactly as it changes the endpoint guard.
 */
// Javadoc kept whole: each @param and @throws needs its line.
@SuppressWarnings("PMD.CommentSize")
@Component
public class ActorPermissions {

    /** Calculates the current effective permission snapshot. */
    private final EffectivePermissionService effectivePermissions;

    /**
     * Creates the reader.
     * @param effectivePermissionService effective permission calculator
     */
    public ActorPermissions(EffectivePermissionService effectivePermissionService) {
        this.effectivePermissions = effectivePermissionService;
    }

    /**
     * Tells whether the account holds a permission right now.
     * @param actorId the acting account
     * @param permission the permission code
     * @return {@code true} when it is effective; absent or unusable accounts hold nothing
     */
    public boolean has(UUID actorId, String permission) {
        return effectivePermissions.snapshot(actorId)
                .map(snapshot -> snapshot.permissions().contains(permission)).orElse(false);
    }

    /**
     * Requires a permission, failing closed.
     * @param actorId the acting account
     * @param permission the permission code
     * @throws ApiException access denied when the permission is not effective
     */
    public void require(UUID actorId, String permission) {
        requireSnapshot(actorId, permission);
    }

    /**
     * Requires a permission and returns its effective scope for the same calculation.
     * @param actorId the acting account
     * @param permission the permission code
     * @return the effective snapshot used to authorize the call
     * @throws ApiException access denied when the permission is not effective
     */
    public EffectivePermissionService.Snapshot requireSnapshot(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot snapshot = effectivePermissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (!snapshot.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
        return snapshot;
    }

    /**
     * Tells whether the account manages people of every role. Without it the
     * account works only on PROFESSOR and GESTOR accounts. Derived from
     * {@code users.users.create}, the permission that only whole-organization
     * administration holds.
     * @param actorId the acting account
     * @return {@code true} for whole-organization scope
     */
    public boolean managesEveryRole(UUID actorId) {
        return has(actorId, UsersPermissions.USERS_CREATE);
    }
}

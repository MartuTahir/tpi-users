package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/** Evaluates user endpoint access using the current effective permissions. */
@Component("usersAuthorization")
public class UsersAuthorization {

    /** Calculates the current effective permission snapshot. */
    private final EffectivePermissionService effectivePermissions;

    /**
     * Creates the method-security evaluator.
     * @param effectivePermissionService effective permission calculator
     */
    public UsersAuthorization(EffectivePermissionService effectivePermissionService) {
        this.effectivePermissions = effectivePermissionService;
    }

    /**
     * Checks the required effective permission, failing closed for invalid accounts.
     * @param authentication trusted gateway identity
     * @param permission required permission code
     * @return whether the person may call the endpoint
     */
    public boolean allowed(Authentication authentication, String permission) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson() || principal.id() == null) {
            return false;
        }
        return effectivePermissions.snapshot(principal.id())
                .map(snapshot -> snapshot.permissions().contains(permission))
                .orElse(false);
    }

    /**
     * Checks that one of the permissions is effective; invalid accounts fail closed.
     * @param authentication trusted gateway identity
     * @param permissions accepted permission codes
     * @return whether the person may call the endpoint
     */
    public boolean allowedAny(Authentication authentication, String... permissions) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson() || principal.id() == null) {
            return false;
        }
        return effectivePermissions.snapshot(principal.id())
                .map(snapshot -> Arrays.stream(permissions).anyMatch(snapshot.permissions()::contains))
                .orElse(false);
    }

    /**
     * Recognizes a person request in the platform namespace for the narrow
     * platform-administrator exceptions that still use the ADMIN role.
     * @param authentication trusted gateway identity
     * @return whether this request has no organization context
     */
    public boolean platformNamespace(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson() || principal.id() == null) {
            return false;
        }
        return principal.organizationId() == null;
    }
}

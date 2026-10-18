package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;

/** Evaluates user endpoint access in legacy role or effective permission mode. */
@Component("usersAuthorization")
public class UsersAuthorization {

    /** Calculates the current effective permission snapshot. */
    private final EffectivePermissionService effectivePermissions;

    /** Selects role fallback or effective permission enforcement. */
    private final Mode mode;

    /**
     * Creates the method-security evaluator.
     * @param effectivePermissionService effective permission calculator
     * @param configuredMode value of {@code AUTHZ_MODE}
     */
    public UsersAuthorization(EffectivePermissionService effectivePermissionService,
                              @Value("${AUTHZ_MODE:${authz.mode:off}}") String configuredMode) {
        this.effectivePermissions = effectivePermissionService;
        this.mode = Mode.parse(configuredMode);
    }

    /** Checks permission mode or the legacy role set selected by {@code AUTHZ_MODE}.
     * @param authentication trusted gateway identity
     * @param permission required permission code
     * @param legacyRoles roles accepted before permission enforcement
     * @return whether the person may call the endpoint
     */
    public boolean allowed(Authentication authentication, String permission, String... legacyRoles) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson() || principal.id() == null) {
            return false;
        }
        if (mode == Mode.OFF) {
            return Arrays.stream(legacyRoles)
                    .anyMatch(role -> authentication.getAuthorities().stream()
                            .anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role)));
        }
        return effectivePermissions.snapshot(principal.id())
                .map(snapshot -> snapshot.permissions().contains(permission))
                .orElse(false);
    }

    /** Supported endpoint authorization modes. */
    private enum Mode {
        /** Keep the role behavior used before the permissions rollout. */
        OFF,

        /** Require the effective permission instead of the role. */
        ON;

        private static Mode parse(String value) {
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "off" -> OFF;
                case "on" -> ON;
                default -> throw new IllegalArgumentException("authz.mode must be 'off' or 'on'");
            };
        }
    }
}

package ar.edu.utn.frc.tup.p4.authz;

import java.util.Objects;

public final class PermissionEvaluator {
    private final AuthzProperties properties;
    private final PermissionCache cache;
    private final LegacyAuthorization legacy;
    private final DecisionLogger logger;

    public PermissionEvaluator(AuthzProperties properties, PermissionCache cache,
                               LegacyAuthorization legacy, DecisionLogger logger) {
        this.properties = properties;
        this.cache = cache;
        this.legacy = legacy;
        this.logger = logger;
    }

    public void require(AuthzIdentity identity, String permission, String[] legacyRoles) {
        require(identity, permission, legacyRoles, false);
    }

    public void require(AuthzIdentity identity, String permission, String[] legacyRoles, boolean sensitive) {
        if (!permission.matches("[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*")) {
            throw new IllegalArgumentException("Permission must have three lowercase segments");
        }
        // Service and assessment credentials remain under the host's scope policy.
        if (identity.excluded()) { return; }
        var mode = properties.getMode();
        Decision decision;
        if (!identity.valid()) {
            decision = Decision.withoutSource(false, "missing_context");
        } else if (mode == AuthzProperties.Mode.OFF) {
            boolean allowed = legacy.allowed(identity, legacyRoles);
            decision = Decision.withoutSource(allowed, allowed ? "legacy_allowed" : "legacy_denied");
        } else {
            Decision evaluated = evaluate(identity, permission, sensitive);
            if (mode == AuthzProperties.Mode.SHADOW) {
                boolean roleAllowed = legacy.allowed(identity, legacyRoles);
                logger.shadowDiff(identity, permission, evaluated, roleAllowed);
                decision = new Decision(roleAllowed, roleAllowed ? "legacy_allowed" : "legacy_denied",
                        evaluated.source(), evaluated.permissionsVersion(), evaluated.cacheAgeSeconds());
            } else {
                decision = evaluated;
            }
        }
        logger.decision(identity, permission, mode, decision);
        if (!decision.allowed()) { throw new PermissionDeniedException(); }
    }

    private Decision evaluate(AuthzIdentity identity, String permission, boolean sensitive) {
        var lookup = cache.get(identity.userId(), !sensitive);
        if (!lookup.available()) { return new Decision(false, lookup.reasonCode(), lookup.source(), null, lookup.ageSeconds()); }
        var snapshot = lookup.snapshot();
        boolean sameOrg = Objects.equals(snapshot.organizationId(), identity.organizationId());
        boolean allowed = sameOrg && snapshot.permissions().contains(permission);
        String reason = !sameOrg ? "organization_mismatch" : !allowed ? "missing_permission" : lookup.reasonCode();
        return new Decision(allowed, reason, lookup.source(), snapshot.version(), lookup.ageSeconds());
    }
}

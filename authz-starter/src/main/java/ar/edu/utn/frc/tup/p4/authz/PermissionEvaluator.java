package ar.edu.utn.frc.tup.p4.authz;

import java.util.Objects;
import java.util.UUID;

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
        require(identity, permission, legacyRoles, sensitive, new String[0]);
    }

    public void require(AuthzIdentity identity, String permission, String[] legacyRoles, boolean sensitive,
                        String[] serviceScopes) {
        if (!permission.matches("[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*")) {
            throw new IllegalArgumentException("Permission must have three lowercase segments");
        }
        if (identity.isAssessment()) { return; }
        if (identity.isService()) {
            java.util.Set<String> declared = serviceScopes == null ? java.util.Set.of()
                    : new java.util.HashSet<>(java.util.Arrays.asList(serviceScopes));
            declared.removeIf(PreAuthorizeSupport::isServiceRole);
            boolean allowed = !declared.isEmpty() && identity.serviceScopes().stream()
                    .filter(scope -> !PreAuthorizeSupport.isServiceRole(scope)).anyMatch(declared::contains);
            String reason = allowed ? "service_scope_granted"
                    : declared.isEmpty() ? "service_scope_not_declared" : "service_scope_missing";
            Decision decision = Decision.withoutSource(allowed, reason);
            logger.decision(identity, permission, properties.getMode(), decision);
            if (!allowed) { throw new PermissionDeniedException(); }
            return;
        }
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
        var lookup = cache.get(identity.userId(), identity.organizationId(), !sensitive);
        if (!lookup.available()) { return new Decision(false, lookup.reasonCode(), lookup.source(), null, lookup.ageSeconds()); }
        var snapshot = lookup.snapshot();
        boolean sameOrg = Objects.equals(snapshot.organizationId(), identity.organizationId());
        boolean allowed = sameOrg && snapshot.permissions().contains(permission);
        String reason = !sameOrg ? "organization_mismatch" : !allowed ? "missing_permission" : lookup.reasonCode();
        return new Decision(allowed, reason, lookup.source(), snapshot.version(), lookup.ageSeconds());
    }

    /** Require the delegated person's permission for a service call attributed to that person. */
    public void requireDelegatedActor(CallerContext caller, UUID resourceOrganizationId,
                                     String permission, boolean sensitive) {
        if (!permission.matches("[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*")) {
            throw new IllegalArgumentException("Permission must have three lowercase segments");
        }
        if (caller == null || !caller.valid() || !caller.actsOnBehalfOfPerson() || resourceOrganizationId == null) {
            AuthzIdentity identity = caller == null ? AuthzIdentity.current(properties.getHeaders()) : caller.logIdentity();
            var decision = Decision.withoutSource(false, "missing_context");
            logger.decision(identity, permission, properties.getMode(), decision);
            throw new PermissionDeniedException();
        }
        AuthzIdentity identity = caller.logIdentity();
        var lookup = cache.get(caller.delegatedUserId(), resourceOrganizationId, !sensitive);
        PermissionSnapshot snapshot = lookup.snapshot();
        boolean sameOrganization = snapshot != null && resourceOrganizationId.equals(snapshot.organizationId());
        boolean allowed = lookup.available() && sameOrganization && snapshot.permissions().contains(permission);
        boolean organizationMismatch = lookup.available() && !sameOrganization;
        String reason = !lookup.available() ? lookup.reasonCode()
                : organizationMismatch ? "organization_mismatch"
                : !allowed ? "missing_permission" : lookup.reasonCode();
        logger.decision(identity, permission, properties.getMode(),
                new Decision(allowed, reason, lookup.source(), allowed ? snapshot.version() : null, lookup.ageSeconds()));
        if (organizationMismatch) { throw new ResourceNotFoundException(); }
        if (!allowed) { throw new PermissionDeniedException(); }
    }
}

package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

public final class ResourceOrgGuard {
    private final AuthzProperties properties;
    private final SupportAccessChecker support;
    private final DecisionLogger logger;

    public ResourceOrgGuard(AuthzProperties properties, SupportAccessChecker support, DecisionLogger logger) {
        this.properties = properties;
        this.support = support;
        this.logger = logger;
    }

    /** Argument must come from the persisted resource row, never from a request parameter or body. */
    public void require(UUID resourceOrganizationId) {
        require(AuthzIdentity.current(properties.getHeaders()), resourceOrganizationId);
    }

    public void require(AuthzIdentity identity, UUID resourceOrganizationId) {
        boolean allowed = false;
        String reason = "organization_mismatch";
        if (!identity.valid()) {
            reason = "missing_context";
        } else if (resourceOrganizationId == null) {
            reason = "missing_resource_organization";
        } else if (identity.organizationId() != null) {
            allowed = identity.organizationId().equals(resourceOrganizationId);
            if (allowed) { reason = "organization_match"; }
        } else {
            try { allowed = support.allowed(identity, resourceOrganizationId); }
            catch (RuntimeException exception) { allowed = false; }
            reason = allowed ? "support_granted" : "support_required";
        }
        logger.decision(identity, null, properties.getMode(), Decision.withoutSource(allowed, reason));
        if (!allowed) { throw new ResourceNotFoundException(); }
    }
}

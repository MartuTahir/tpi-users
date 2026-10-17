package ar.edu.utn.frc.tup.p4.authz;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

public final class ResourceOrgGuard {
    private final AuthzProperties properties;
    private final SupportGrantPermissionChecker support;
    private final DecisionLogger logger;

    public ResourceOrgGuard(AuthzProperties properties, SupportGrantPermissionChecker support, DecisionLogger logger) {
        this.properties = properties;
        this.support = support;
        this.logger = logger;
    }

    /** Convenience for direct person requests; argument must come from the persisted resource row. */
    public void require(UUID resourceOrganizationId) {
        require(CallerContext.person(AuthzIdentity.current(properties.getHeaders())), resourceOrganizationId);
    }

    public void require(AuthzIdentity identity, UUID resourceOrganizationId) {
        require(identity == null ? null : CallerContext.person(identity), resourceOrganizationId);
    }

    /** The organization must be resolved from the persisted row, not a request value. */
    public void require(CallerContext caller, UUID resourceOrganizationId) {
        require(caller, resourceOrganizationId, false);
    }

    private void require(CallerContext caller, UUID resourceOrganizationId, boolean assessmentBound) {
        boolean allowed = false;
        String reason = "organization_mismatch";
        if (caller == null || !caller.valid()) {
            reason = "missing_context";
        } else if (resourceOrganizationId == null) {
            reason = "missing_resource_organization";
        } else if (caller.type() == CallerType.PERSON) {
            allowed = resourceOrganizationId.equals(caller.organizationId());
        } else if (caller.type() == CallerType.ASSESSMENT) {
            allowed = assessmentBound && resourceOrganizationId.equals(caller.organizationId());
        } else if (caller.type() == CallerType.PLATFORM) {
            if (!caller.supportSession() || !resourceOrganizationId.equals(caller.organizationId())) {
                reason = "support_required";
            } else {
                try { allowed = support.hasCurrentGrant(caller.principalUserId(), resourceOrganizationId); }
                catch (RuntimeException exception) { allowed = false; }
                reason = allowed ? "support_granted" : "organization_mismatch";
            }
        } else if (caller.type() == CallerType.SERVICE) {
            // Service scopes are checked by the host. Ownership still comes from the resource row.
            allowed = true;
        }
        if (allowed) { reason = "organization_match"; }
        logger.decision(caller == null ? emptyIdentity() : caller.logIdentity(), null,
                properties.getMode(), Decision.withoutSource(allowed, reason));
        if (!allowed) { throw new ResourceNotFoundException(); }
    }

    public <R> void require(CallerContext caller, R persistedResource,
                            ResourceOrganizationResolver<? super R> organizationResolver) {
        require(caller, persistedResource, organizationResolver, false);
    }

    private <R> void require(CallerContext caller, R persistedResource,
                             ResourceOrganizationResolver<? super R> organizationResolver,
                             boolean assessmentBound) {
        if (persistedResource == null) { throw notFound(caller, "missing_resource"); }
        UUID organizationId = resolve(caller, () -> organizationResolver.organizationIdFrom(persistedResource));
        require(caller, organizationId, assessmentBound);
    }

    public <R> void require(R persistedResource, ResourceOrganizationResolver<? super R> organizationResolver) {
        require(CallerContext.person(AuthzIdentity.current(properties.getHeaders())), persistedResource, organizationResolver);
    }

    public <R, P> void requireViaParent(CallerContext caller, R persistedResource,
                                        ParentResourceResolver<? super R, ? extends P> parentResolver,
                                        ResourceOrganizationResolver<? super P> parentOrganizationResolver) {
        if (persistedResource == null) { throw notFound(caller, "missing_resource"); }
        P parent = resolve(caller, () -> parentResolver.parentFrom(persistedResource));
        if (parent == null) { throw notFound(caller, "missing_parent_resource"); }
        require(caller, parent, parentOrganizationResolver);
    }

    /** Derive a new row's organization from its persisted parent; never copy a request organization. */
    public <P> UUID organizationFromParent(CallerContext caller, P persistedParent,
                                          ResourceOrganizationResolver<? super P> parentOrganizationResolver) {
        if (persistedParent == null) { throw notFound(caller, "missing_parent_resource"); }
        UUID organizationId = resolve(caller, () -> parentOrganizationResolver.organizationIdFrom(persistedParent));
        require(caller, organizationId);
        return organizationId;
    }

    /** Validate that two persisted rows used by a create/link operation share one organization. */
    public <L, R> void requireSameOrganization(CallerContext caller, L firstPersistedRow,
                                              ResourceOrganizationResolver<? super L> firstOrganizationResolver,
                                              R secondPersistedRow,
                                              ResourceOrganizationResolver<? super R> secondOrganizationResolver) {
        if (firstPersistedRow == null || secondPersistedRow == null) { throw notFound(caller, "missing_resource"); }
        UUID resourceOrganization = resolve(caller,
                () -> firstOrganizationResolver.organizationIdFrom(firstPersistedRow));
        UUID parentOrganization = resolve(caller,
                () -> secondOrganizationResolver.organizationIdFrom(secondPersistedRow));
        if (resourceOrganization == null || !resourceOrganization.equals(parentOrganization)) {
            throw notFound(caller, "organization_mismatch");
        }
        require(caller, resourceOrganization);
    }

    /**
     * Resolve the query scope before paging/counting. For services and assessments the supplied
     * value must come from a persisted parent, attempt or queued context.
     */
    public UUID queryOrganization(CallerContext caller, UUID resolvedOrganizationId) {
        require(caller, resolvedOrganizationId);
        return resolvedOrganizationId;
    }

    /** Capture organization and attribution at enqueue time, alongside resource ids and idempotency. */
    public <R> OrganizationJobContext captureAsyncContext(CallerContext caller, R persistedResource,
                                                          ResourceOrganizationResolver<? super R> organizationResolver,
                                                          Set<UUID> resourceIds, String idempotencyKey) {
        UUID organizationId = resolve(caller, () -> organizationResolver.organizationIdFrom(persistedResource));
        require(caller, organizationId);
        return new OrganizationJobContext(organizationId, caller.attributedUserId(), resourceIds, idempotencyKey);
    }

    /** Workers use their own service credential and verify the queued organization against each row. */
    public <R> void requireAsyncContext(CallerContext worker, OrganizationJobContext queuedContext,
                                       UUID persistedResourceId, R persistedResource,
                                       ResourceOrganizationResolver<? super R> organizationResolver) {
        if (worker == null || worker.type() != CallerType.SERVICE || queuedContext == null
                || persistedResourceId == null || persistedResource == null
                || !queuedContext.resourceIds().contains(persistedResourceId)) {
            throw notFound(worker, "missing_context");
        }
        UUID organizationId = resolve(worker, () -> organizationResolver.organizationIdFrom(persistedResource));
        require(worker, organizationId);
        if (!queuedContext.organizationId().equals(organizationId)) {
            throw notFound(worker, "organization_mismatch");
        }
    }

    /** Bind an assessment caller to the attempt row before guarding an attempt or its resources. */
    public <A> void requireAssessmentAttempt(CallerContext caller, A persistedAttempt,
                                              Function<? super A, UUID> attemptIdResolver,
                                              ResourceOrganizationResolver<? super A> organizationResolver) {
        requireAssessmentAttemptRow(caller, persistedAttempt, attemptIdResolver, organizationResolver);
    }

    /** Bind an assessment-owned resource to the exact persisted attempt in its row or parent. */
    public <R> void requireAssessmentResource(CallerContext caller, R persistedResource,
                                               Function<? super R, UUID> attemptIdResolver,
                                               ResourceOrganizationResolver<? super R> organizationResolver) {
        if (caller == null || caller.type() != CallerType.ASSESSMENT || persistedResource == null) {
            throw notFound(caller, "missing_context");
        }
        UUID rowAttemptId = resolve(caller, () -> attemptIdResolver.apply(persistedResource));
        if (!caller.attemptId().equals(rowAttemptId)) { throw notFound(caller, "organization_mismatch"); }
        require(caller, persistedResource, organizationResolver, true);
    }

    public <A> UUID queryAssessmentOrganization(CallerContext caller, A persistedAttempt,
                                                 Function<? super A, UUID> attemptIdResolver,
                                                 ResourceOrganizationResolver<? super A> organizationResolver) {
        return requireAssessmentAttemptRow(caller, persistedAttempt, attemptIdResolver, organizationResolver);
    }

    public <A> OrganizationJobContext captureAssessmentAsyncContext(
            CallerContext caller, A persistedAttempt, Function<? super A, UUID> attemptIdResolver,
            ResourceOrganizationResolver<? super A> organizationResolver, Set<UUID> resourceIds,
            String idempotencyKey) {
        UUID organizationId = requireAssessmentAttemptRow(caller, persistedAttempt, attemptIdResolver, organizationResolver);
        return new OrganizationJobContext(organizationId, null, resourceIds, idempotencyKey);
    }

    private <A> UUID requireAssessmentAttemptRow(CallerContext caller, A persistedAttempt,
                                                  Function<? super A, UUID> attemptIdResolver,
                                                  ResourceOrganizationResolver<? super A> organizationResolver) {
        if (caller == null || caller.type() != CallerType.ASSESSMENT || persistedAttempt == null) {
            throw notFound(caller, "missing_context");
        }
        UUID rowAttemptId = resolve(caller, () -> attemptIdResolver.apply(persistedAttempt));
        if (!caller.attemptId().equals(rowAttemptId)) { throw notFound(caller, "organization_mismatch"); }
        UUID organizationId = resolve(caller, () -> organizationResolver.organizationIdFrom(persistedAttempt));
        require(caller, organizationId, true);
        return organizationId;
    }

    private <T> T resolve(CallerContext caller, java.util.function.Supplier<T> resolver) {
        try { return resolver.get(); }
        catch (RuntimeException exception) { throw notFound(caller, "organization_mismatch"); }
    }

    private ResourceNotFoundException notFound(CallerContext caller, String reason) {
        logger.decision(caller == null ? emptyIdentity() : caller.logIdentity(), null,
                properties.getMode(), Decision.withoutSource(false, reason));
        return new ResourceNotFoundException();
    }

    private static AuthzIdentity emptyIdentity() {
        return new AuthzIdentity(null, null, Set.of(), false, false, null, null, null);
    }
}

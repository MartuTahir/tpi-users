package ar.edu.utn.frc.tup.p4.authz;

import java.util.Set;
import java.util.UUID;

/**
 * Typed identity assembled by the host from gateway-validated headers or a verified credential.
 * Do not construct this from client-supplied values or forward an originator JWT to a worker.
 */
public record CallerContext(
        CallerType type,
        UUID principalUserId,
        UUID organizationId,
        UUID delegatedUserId,
        UUID attemptId,
        String servicePrincipal,
        Set<String> scopes,
        boolean supportSession,
        AuthzIdentity correlationIdentity) {

    public CallerContext {
        java.util.Objects.requireNonNull(type, "type");
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }

    /** Use only with a valid person identity created from the gateway's validated headers. */
    public static CallerContext person(AuthzIdentity identity) {
        java.util.Objects.requireNonNull(identity, "identity");
        return new CallerContext(CallerType.PERSON, identity.userId(), identity.organizationId(),
                null, null, null, Set.of(), false, identity);
    }

    /**
     * The organization and support flag must come from a gateway-validated support session.
     * The checker still verifies the current grant in Users for every protected operation.
     */
    public static CallerContext platform(UUID platformUserId, UUID grantedOrganizationId,
                                         boolean supportSession, AuthzIdentity correlationIdentity) {
        return new CallerContext(CallerType.PLATFORM, platformUserId, grantedOrganizationId,
                null, null, null, Set.of(), supportSession, correlationIdentity);
    }

    /** Call only after validating the service credential and its destination scope policy. */
    public static CallerContext service(String servicePrincipal, Set<String> validatedScopes,
                                        UUID delegatedUserId, AuthzIdentity correlationIdentity) {
        return new CallerContext(CallerType.SERVICE, null, null, delegatedUserId,
                null, servicePrincipal, validatedScopes, false, correlationIdentity);
    }

    /** Organization must be resolved from the persisted attempt, and the token's scopes verified. */
    public static CallerContext assessment(UUID attemptId, UUID attemptOrganizationId,
                                           Set<String> validatedScopes, AuthzIdentity correlationIdentity) {
        return new CallerContext(CallerType.ASSESSMENT, null, attemptOrganizationId, null,
                attemptId, null, validatedScopes, false, correlationIdentity);
    }

    public boolean valid() {
        return switch (type) {
            case PERSON -> principalUserId != null && organizationId != null
                    && correlationIdentity != null && correlationIdentity.valid() && !correlationIdentity.excluded();
            case PLATFORM -> principalUserId != null;
            case SERVICE -> servicePrincipal != null && !servicePrincipal.isBlank();
            case ASSESSMENT -> attemptId != null && organizationId != null;
        };
    }

    public boolean actsOnBehalfOfPerson() {
        return type == CallerType.SERVICE && delegatedUserId != null;
    }

    /** The actor to persist for attribution; autonomous service and assessment calls return null. */
    public UUID attributedUserId() {
        return switch (type) {
            case PERSON, PLATFORM -> principalUserId;
            case SERVICE -> delegatedUserId;
            case ASSESSMENT -> null;
        };
    }

    /** Scope checks stay separate from person permissions and organization checks. */
    public void requireScope(String requiredScope) {
        if (requiredScope == null || requiredScope.isBlank()
                || (type != CallerType.SERVICE && type != CallerType.ASSESSMENT)
                || !scopes.contains(requiredScope)) {
            throw new PermissionDeniedException();
        }
    }

    AuthzIdentity logIdentity() {
        AuthzIdentity source = correlationIdentity;
        UUID actorId = switch (type) {
            case PERSON, PLATFORM -> principalUserId;
            case SERVICE -> delegatedUserId;
            case ASSESSMENT -> null;
        };
        UUID callerOrganizationId = switch (type) {
            case PERSON, PLATFORM, ASSESSMENT -> organizationId;
            case SERVICE -> null;
        };
        String principalType = switch (type) {
            case PERSON, PLATFORM -> "user";
            case SERVICE -> "service";
            case ASSESSMENT -> "assessment";
        };
        return new AuthzIdentity(actorId, callerOrganizationId,
                source == null ? Set.of() : source.roles(), type == CallerType.SERVICE || type == CallerType.ASSESSMENT,
                valid(), source == null ? null : source.traceId(), source == null ? null : source.requestId(),
                source == null ? null : source.traceparent(), principalType, Set.of());
    }

}

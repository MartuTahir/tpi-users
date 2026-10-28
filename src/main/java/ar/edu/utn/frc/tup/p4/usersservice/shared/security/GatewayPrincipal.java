package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.UUID;

public record GatewayPrincipal(String principalType, UUID id, String serviceId, String sessionId,
                               UUID organizationId) {

    /** Builds a principal with session context and no organization context. */
    public GatewayPrincipal(String type, UUID principalId, String clientId, String currentSessionId) {
        this(type, principalId, clientId, currentSessionId, null);
    }

    /** Builds a principal without session context (services and legacy tests). */
    public GatewayPrincipal(String type, UUID principalId, String clientId) {
        this(type, principalId, clientId, null, null);
    }

    /**
     * Reports whether this principal is a human user.
     *
     * @return {@code true} when the gateway marked this principal as a person,
     *         {@code false} otherwise (service clients, anonymous calls, ...).
     */
    public boolean isPerson() {
        return "user".equals(principalType);
    }

    /**
     * Reports whether this principal is a microservice client.
     *
     * @return {@code true} when the gateway marked this principal as a service
     */
    public boolean isService() {
        return "service".equals(principalType);
    }
}

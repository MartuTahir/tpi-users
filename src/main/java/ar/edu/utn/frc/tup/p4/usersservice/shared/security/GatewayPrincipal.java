package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.UUID;

public record GatewayPrincipal(String principalType, UUID id, String serviceId, String sessionId) {

    /** Builds a principal without session context (services and legacy tests). */
    public GatewayPrincipal(String type, UUID principalId, String clientId) {
        this(type, principalId, clientId, null);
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

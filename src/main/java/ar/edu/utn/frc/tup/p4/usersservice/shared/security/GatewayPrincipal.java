package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.UUID;

public record GatewayPrincipal(String principalType, UUID id, String serviceId) {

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

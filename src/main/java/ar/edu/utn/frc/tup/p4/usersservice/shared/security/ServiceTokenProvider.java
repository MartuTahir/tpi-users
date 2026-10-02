package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.Set;

/**
 * Supplies this service's own client_credentials-style token for an outbound
 * call to another micro. Lives in shared/ so users/ can call a peer without
 * crossing into auth/, where the signing key is.
 */
public interface ServiceTokenProvider {

    /**
     * Returns a service token for one destination, reused until close to expiry.
     *
     * @param audience the destination service, e.g. {@code course-service}
     * @param scopes the scopes the call needs
     * @return the compact signed token
     */
    String tokenFor(String audience, Set<String> scopes);
}

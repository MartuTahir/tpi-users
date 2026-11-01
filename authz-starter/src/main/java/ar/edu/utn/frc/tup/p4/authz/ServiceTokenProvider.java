package ar.edu.utn.frc.tup.p4.authz;

import java.util.Collection;
import java.util.UUID;

/** Supplies short-lived service tokens. Never returns a person's token. */
@FunctionalInterface
public interface ServiceTokenProvider {
    String token(String audience, Collection<String> scopes, UUID onBehalfOf, UUID organizationId);
}

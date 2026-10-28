package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

/** Resolves organization ownership from an already-loaded persisted row. */
@FunctionalInterface
public interface ResourceOrganizationResolver<R> {
    UUID organizationIdFrom(R persistedResource);
}

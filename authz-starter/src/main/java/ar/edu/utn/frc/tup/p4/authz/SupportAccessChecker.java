package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

/** Host validates the temporary, justified and audited platform.support.access grant. */
@FunctionalInterface
public interface SupportAccessChecker {
    boolean allowed(AuthzIdentity identity, UUID resourceOrganizationId);

    static SupportAccessChecker denyAll() { return (identity, organizationId) -> false; }
}

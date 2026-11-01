package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

/** Organization-context contract applied to a Users route. */
public enum OrganizationRouteClass {
    /** Service call that must carry an organization. */
    SERVICE_TENANT,
    /** Service call that is valid without an organization. */
    SERVICE_ORGLESS,
    /** Platform-only call, never scoped to an organization. */
    PLATFORM,
    /** Route that accepts no service identity at all. */
    NON_SERVICE
}

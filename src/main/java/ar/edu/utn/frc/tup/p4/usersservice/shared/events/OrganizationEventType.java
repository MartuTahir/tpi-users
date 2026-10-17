package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/** Organization lifecycle event types reserved for the O4a/O4b publishers. */
public enum OrganizationEventType {
    /** Organization was first created. */
    ORGANIZATION_CREATED,
    /** Organization profile data was updated. */
    ORGANIZATION_UPDATED,
    /** Organization was suspended. */
    ORGANIZATION_SUSPENDED,
    /** Organization was reactivated. */
    ORGANIZATION_REACTIVATED
}

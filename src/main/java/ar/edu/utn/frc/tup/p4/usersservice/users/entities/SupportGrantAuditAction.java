package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

/** Actions recorded for the lifetime and use of a support grant. */
public enum SupportGrantAuditAction {
    /** A support grant was created. */
    CREATED,
    /** A support session was issued using the grant. */
    USED,
    /** A support grant was revoked. */
    REVOKED,
    /** A consumer checked the current grant before exposing organization data. */
    CHECKED,
    /** A consumer requested support access without a current grant. */
    DENIED
}

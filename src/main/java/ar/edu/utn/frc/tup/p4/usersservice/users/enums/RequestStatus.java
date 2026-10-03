package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/**
 * Lifecycle of a whitelist request.
 */
public enum RequestStatus {
    /** Waiting for an admin decision. */
    PENDING,
    /** Accepted by an admin. */
    APPROVED,
    /** Rejected by an admin. */
    REJECTED,
    /** Deadline elapsed without a decision. */
    EXPIRED
}

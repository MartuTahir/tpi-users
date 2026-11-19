package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/** Lifecycle of a user account, from creation to logical deactivation. */
public enum AccountStatus {
    /** Just created; blocked until the activation link is used. */
    PENDING_EMAIL,
    /** Email activated; a STUDENT still waiting on course validation. */
    PENDING_COURSE,
    /** Passed every gate; the account can use the platform normally. */
    ACTIVE,
    /** Temporarily disabled by a platform operator without deleting its history. */
    SUSPENDED,
    /** Logically deactivated (non-negotiable 6); a terminal state. */
    DEACTIVATED
}

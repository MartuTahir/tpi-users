package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/**
 * Classification status of a submitted email in the batch roster lookup.
 */
public enum BatchEmailStatus {
    /** An active (non-deleted) user account exists for the email. */
    REGISTERED,
    /** No active user exists, but an active whitelist entry exists. */
    INVITED,
    /** Neither an active user nor an active whitelist entry exists. */
    NOT_FOUND,
    /** The submitted string is blank, malformed, spaced, or over 254 chars. */
    INVALID
}

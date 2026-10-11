package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/** Lifecycle states persisted for staff invitations. */
public enum StaffInvitationState {
    /** Link is ready to be opened. */
    ISSUED,
    /** Registration details have been staged. */
    REGISTERING,
    /** Mailbox OTP is pending. */
    OTP_PENDING,
    /** Mailbox was verified and invitation consumed. */
    VERIFIED,
    /** A newer invitation replaced this one. */
    SUPERSEDED,
    /** An administrator revoked this invitation. */
    REVOKED,
    /** Invitation TTL elapsed. */
    EXPIRED,
    /** Invitation is locked after failed verification attempts. */
    LOCKED
}

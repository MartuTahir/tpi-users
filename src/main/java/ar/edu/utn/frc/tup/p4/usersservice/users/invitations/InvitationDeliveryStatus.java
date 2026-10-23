package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/**
 * Delivery state of the mail behind one course invitation link, kept inside
 * {@link InvitationTokenState}. It mirrors the statuses Notifications reports
 * (E5) and never contains {@code EXPIRED}: expiry belongs to the link's
 * {@code expiresAt}, not to the provider.
 */
public enum InvitationDeliveryStatus {

    /** The mail request is queued; no delivery result has been applied yet. */
    QUEUED,

    /** The provider accepted the message. It does not prove it reached the inbox. */
    SENT,

    /** The provider refused the message, or the relay reported a failure. */
    FAILED,

    /** The provider reported a bounce. Terminal: no later result moves it. */
    BOUNCED
}

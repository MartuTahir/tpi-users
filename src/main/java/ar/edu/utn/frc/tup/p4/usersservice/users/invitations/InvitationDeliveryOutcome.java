package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/**
 * What the consumer did with one delivery result. It is not persisted: it
 * tells the listener how to log the outcome and lets tests pin each branch
 * without reading Redis.
 */
public enum InvitationDeliveryOutcome {

    /** The result moved the token state and was saved. */
    APPLIED,

    /** The result was valid but did not apply: duplicate, out of order or not allowed. */
    IGNORED,

    /** No live token is indexed by that mail id: expired, revoked or rotated. */
    UNKNOWN,

    /** The token is still readable but its link already expired. */
    EXPIRED
}

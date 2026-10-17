package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.UUID;

/**
 * Published inside the transaction of every change that alters what someone
 * may do, so the outbox and the audit can record it atomically with the change.
 *
 * @param scope how wide the change is
 * @param userId the account, for a change to one account
 * @param packId the pack, for a change to a pack
 * @param organizationId the organization concerned, null for the platform
 * @param actorId who made the change, null when the system did
 * @param operation what was done, in words for the audit
 * @param detail the permission code or the pack key concerned
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
public record AccessChanged(Scope scope, UUID userId, UUID packId, UUID organizationId, UUID actorId,
                            String operation, String detail) {

    /** How wide a change is, as in the {@code PERMISSIONS_CHANGED} event. */
    public enum Scope {

        /** One account. */
        USER,

        /** Every holder of one pack. */
        PACK
    }
}

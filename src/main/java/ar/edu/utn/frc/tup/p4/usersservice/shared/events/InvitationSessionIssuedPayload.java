package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the identity audit event {@code INVITATION_SESSION_ISSUED},
 * published to {@code identity.audit.events} in the transaction that emits the
 * magic-link session. The magic link replaces password and second factor for
 * this use, so every session it emits must be auditable.
 *
 * @param userId account that signed in
 * @param rosterEntryId entry whose link was redeemed
 * @param courseCohortId cohort the entry belongs to
 * @param occurredAt when the session was issued
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationSessionIssuedPayload(
        UUID userId,
        UUID rosterEntryId,
        UUID courseCohortId,
        Instant occurredAt) {
}

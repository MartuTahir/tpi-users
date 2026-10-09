package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the identity audit event {@code INVITATION_TOKEN_LOCKED},
 * published to {@code identity.audit.events} when the wrong-code budget of an
 * invitation is exhausted and the link is burned.
 *
 * @param rosterEntryId entry whose link was locked
 * @param courseCohortId cohort the entry belongs to
 * @param attempts wrong codes counted before locking
 * @param occurredAt when the link was locked
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationTokenLockedPayload(
        UUID rosterEntryId,
        UUID courseCohortId,
        int attempts,
        Instant occurredAt) {
}

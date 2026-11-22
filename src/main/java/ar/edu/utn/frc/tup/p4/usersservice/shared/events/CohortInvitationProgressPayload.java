package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of {@code COHORT_INVITATION_PROGRESS} (E3), consumed by Cursos on
 * {@code users.events}. One step of one student's invitation. Field names
 * mirror {@code UserEventPayloads.CohortInvitationProgress} in Cursos, which
 * requires a non-null {@code userId} for {@code REDEEMED}.
 *
 * @param rosterEntryId entry the student walks through
 * @param courseCohortId cohort the entry belongs to
 * @param step REGISTERED (OTP verified), REDEEMED (code accepted) or LOCKED
 * @param userId account behind the entry, null while it does not exist yet
 * @param studentNumber legajo of that account, null when it has none (and on LOCKED)
 * @param occurredAt when the step happened
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record CohortInvitationProgressPayload(
        UUID rosterEntryId,
        UUID courseCohortId,
        String step,
        UUID userId,
        String studentNumber,
        Instant occurredAt) {
}

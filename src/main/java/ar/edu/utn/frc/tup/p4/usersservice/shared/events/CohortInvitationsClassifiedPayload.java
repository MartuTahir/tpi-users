package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Payload of {@code COHORT_INVITATIONS_CLASSIFIED} (E2), consumed by Cursos on
 * {@code users.events}. One entry per roster row of the request, SKIPPED rows
 * included; {@code expiresAt} is the real expiry of the link. Field names
 * mirror {@code UserEventPayloads.CohortInvitationsClassified} in Cursos.
 *
 * @param batchId batch the classification answers
 * @param courseCohortId cohort the batch belongs to
 * @param entries classification of every roster row of the batch
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record CohortInvitationsClassifiedPayload(
        UUID batchId,
        UUID courseCohortId,
        List<ClassifiedEntryPayload> entries) {

    /**
     * Classification of one roster row.
     *
     * @param rosterEntryId entry the classification is about
     * @param kind NEW, EXISTING, RESUME or SKIPPED
     * @param reason NOT_A_STUDENT, DEACTIVATED, or null when not skipped
     * @param expiresAt real link expiry, or null when the row was skipped
     * @param mailQueued true when a mail request was queued for this entry (a
     *                   MAIL_DELIVERY_RESULT will follow), false when a live
     *                   link was reused and no mail will be sent, null when
     *                   the row was skipped
     */
    public record ClassifiedEntryPayload(
            UUID rosterEntryId,
            String kind,
            String reason,
            Instant expiresAt,
            Boolean mailQueued) {
    }
}

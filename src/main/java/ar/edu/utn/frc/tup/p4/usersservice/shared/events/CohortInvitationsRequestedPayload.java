package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

/**
 * Payload of {@code COHORT_INVITATIONS_REQUESTED} (E1), published by Cursos on
 * {@code courses.events}. Field names mirror
 * {@code CourseEventPayloads.CohortInvitationsRequested} there, so the two
 * sides of the topic stay the same contract.
 *
 * @param batchId stable batch identifier; Cursos derives the eventId from it
 * @param courseCohortId cohort whose roster is being invited
 * @param courseName name shown to the student in the mail
 * @param linkTtlSeconds TTL Cursos asks for; Usuarios clamps it
 * @param resend whether links already sent must be replaced
 * @param entries mail and roster entry of each candidate
 * @param organizationId optional course origin supplied by Courses
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record CohortInvitationsRequestedPayload(
        UUID batchId,
        UUID courseCohortId,
        String courseName,
        long linkTtlSeconds,
        boolean resend,
        List<InvitationEntryPayload> entries,
        @JsonProperty("organization_id") UUID organizationId) {

    /** Keeps the current Courses event shape compatible while its source is absent. */
    public CohortInvitationsRequestedPayload(UUID legacyBatchId, UUID legacyCourseCohortId,
                                             String legacyCourseName, long legacyLinkTtlSeconds,
                                             boolean legacyResend, List<InvitationEntryPayload> legacyEntries) {
        this(legacyBatchId, legacyCourseCohortId, legacyCourseName, legacyLinkTtlSeconds,
                legacyResend, legacyEntries, null);
    }

    /**
     * One roster row to invite.
     *
     * @param rosterEntryId entry the link belongs to
     * @param email institutional e-mail of the candidate
     */
    public record InvitationEntryPayload(UUID rosterEntryId, String email) {
    }
}

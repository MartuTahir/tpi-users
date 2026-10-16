package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * State of one magic link, serialized into Redis under
 * {@code invit:token:{sha256}}; the plaintext token never reaches the store
 * nor a log line. It carries everything the flow needs to recover: the
 * classification at issue time (using the link re-classifies), the roster
 * entry, the cohort, the normalized e-mail, the course name shown by
 * {@code peek} and the real expiry reported to Cursos in E2.
 *
 * @param version format version of the stored JSON, serialized as {@code v}
 * @param kind classification at issue time
 * @param rosterEntryId roster entry the link belongs to
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail the link was sent to
 * @param courseName name shown to the student
 * @param expiresAt real expiry of the link
 * @param organizationId organization bound to the token, or null before first public use
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationTokenState(
        @JsonProperty("v") int version,
        InvitationKind kind,
        UUID rosterEntryId,
        UUID courseCohortId,
        String email,
        String courseName,
        Instant expiresAt,
        @JsonProperty("organization_id") UUID organizationId) {

    /** Only version this service writes or reads today. */
    public static final int CURRENT_VERSION = 1;

    /** Preserves the original constructor for unbound contract fixtures.
     *
     * @param stateVersion serialized state format
     * @param invitationKind invitation type
     * @param entryId roster entry identifier
     * @param cohortId course cohort identifier
     * @param recipientEmail normalized recipient email
     * @param displayCourseName course name shown to the student
     * @param expiry invitation expiration time
     */
    public InvitationTokenState(int stateVersion, InvitationKind invitationKind, UUID entryId,
                                UUID cohortId, String recipientEmail, String displayCourseName, Instant expiry) {
        this(stateVersion, invitationKind, entryId, cohortId, recipientEmail, displayCourseName, expiry, null);
    }

    /** Validates every component so a malformed stored value cannot leak in. */
    public InvitationTokenState {
        if (version != CURRENT_VERSION) {
            throw new IllegalArgumentException("Unsupported invitation token version: " + version);
        }
        Objects.requireNonNull(kind, "kind is required");
        Objects.requireNonNull(rosterEntryId, "rosterEntryId is required");
        Objects.requireNonNull(courseCohortId, "courseCohortId is required");
        Objects.requireNonNull(email, "email is required");
        Objects.requireNonNull(courseName, "courseName is required");
        Objects.requireNonNull(expiresAt, "expiresAt is required");
    }
}

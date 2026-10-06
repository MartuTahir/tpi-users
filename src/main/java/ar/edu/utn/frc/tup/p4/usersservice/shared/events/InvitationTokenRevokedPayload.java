package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the identity audit event {@code INVITATION_TOKEN_REVOKED},
 * published when an ADMIN revokes the live links of a cohort, or of one
 * (cohort, e-mail) pair. It never carries a token nor a link.
 *
 * @param courseCohortId cohort whose links were revoked
 * @param email the revoked address, or {@code null} when the whole cohort was
 * @param revokedBy the administrator who performed the revocation
 * @param occurredAt when the revocation was requested
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationTokenRevokedPayload(
        UUID courseCohortId,
        String email,
        UUID revokedBy,
        Instant occurredAt) {
}

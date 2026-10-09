package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the identity audit event {@code INVITATION_TOKEN_ISSUED},
 * published to {@code identity.audit.events} in the same transaction that
 * writes E2 and E4. It never carries the token nor the link (AGENTS.md rule 7).
 *
 * @param rosterEntryId entry the link belongs to
 * @param courseCohortId cohort the invitation belongs to
 * @param kind classification the token was issued for
 * @param expiresAt real expiry of the issued link
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationTokenIssuedPayload(
        UUID rosterEntryId,
        UUID courseCohortId,
        InvitationKind kind,
        Instant expiresAt) {
}

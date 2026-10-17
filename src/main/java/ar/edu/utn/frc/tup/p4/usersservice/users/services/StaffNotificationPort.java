package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import java.time.Instant;
import java.util.UUID;

/** Transactional outbox boundary for staff invitation mail. */
// Checkstyle requires one @param tag per method argument, exceeding PMD's Javadoc size cap.
@SuppressWarnings("PMD.CommentSize")
public interface StaffNotificationPort {
    /**
     * @param requestedEmail address requesting access
     * @param reason optional request reason
     * @param requestId request identifier
     * @param organizationId organization of the persisted request, or null for platform scope
     */
    void requestSubmitted(UUID requestId, UUID organizationId, String requestedEmail, String reason);

    /**
     * @param requestedEmail address requesting access
     * @param firstNames recipient name
     * @param result review result
     * @param reason optional review reason
     * @param requesterUserId user who resolved the request
     * @param requestId request identifier
     */
    void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                         RequestStatus result, String reason, UUID requesterUserId);

    /**
     * @param email recipient address
     * @param role invited staff role
     * @param firstNames recipient name
     * @param rawLink one-time link, passed only to the outbox writer
     * @param invitationId invitation identifier
     * @param organizationId organization owning the invitation, or null for a platform invitation
     * @param expiresAt invitation expiry instant
     */
    void staffInvitationIssued(UUID invitationId, UUID organizationId, String email, Role role,
                               String firstNames, String rawLink, Instant expiresAt);
}

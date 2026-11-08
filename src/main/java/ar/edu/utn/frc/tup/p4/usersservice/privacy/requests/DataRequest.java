package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import java.time.Instant;
import java.util.UUID;

/**
 * One data-subject request as stored.
 *
 * @param id                request id
 * @param number            DR-YYYY-NNNNNN
 * @param scopeKey          organization id of the person, or PLATFORM
 * @param userId            the person the request is about
 * @param type              right being exercised
 * @param status            lifecycle state
 * @param locale            es, en or pt: language of the notices
 * @param requesterType     SELF, LEGAL_REPRESENTATIVE, ATTORNEY or HEIR
 * @param channel           PROFILE, STAFF_WRITTEN or CONTACT_CHANNEL
 * @param intakeBy          staff member who logged it, or null
 * @param declaredReceivedAt when it was received (the deadline starts here)
 * @param responseChannel   SCREEN, EMAIL or OFFICIAL_CHANNEL
 * @param tier              who resolves it, fixed at creation
 * @param tierReason        why it is not ORGANIZATION, or null
 * @param dueAt             legal deadline
 * @param warningAt         when the reminder fires
 * @param overdue           deadline passed (never closes the request)
 * @param identityMethod    REAUTH or ADMIN_VERIFIED, or null while unverified
 * @param decision          resolver decision, or null
 * @param decisionNorm      legal basis of a rejection or partial decision
 * @param scopeDataKeys     data keys the request is limited to, comma separated, or null
 * @param createdAt         creation instant
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
public record DataRequest(UUID id, String number, String scopeKey, UUID userId,
                          DataRequestType type, DataRequestStatus status, String locale,
                          RequesterType requesterType, String channel, UUID intakeBy,
                          Instant declaredReceivedAt, String responseChannel,
                          ResolutionTier tier, String tierReason, Instant dueAt,
                          Instant warningAt, boolean overdue, String identityMethod,
                          DataRequestDecision decision, String decisionNorm,
                          String scopeDataKeys, Instant createdAt) {

    /** @return the organization the request belongs to, or null for platform accounts */
    public UUID organizationId() {
        return "PLATFORM".equals(scopeKey) ? null : UUID.fromString(scopeKey);
    }
}

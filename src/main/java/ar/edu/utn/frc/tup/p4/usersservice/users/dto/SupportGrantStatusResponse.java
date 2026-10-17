package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/** Current support concession validated for one delegated browser session.
 * @param grantId persisted concession identifier
 * @param platformUserId delegated platform actor
 * @param organizationId organization scoped by the grant
 * @param expiresAt grant expiration instant
 */
@SuppressWarnings("PMD.CommentSize")
public record SupportGrantStatusResponse(
        @JsonProperty("grant_id") UUID grantId,
        @JsonProperty("platform_user_id") UUID platformUserId,
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("expires_at") Instant expiresAt) {

    /** @param grant validated current concession */
    public static SupportGrantStatusResponse from(SupportGrantService.CurrentGrant grant) {
        return new SupportGrantStatusResponse(grant.grantId(), grant.platformUserId(),
                grant.organizationId(), grant.expiresAt());
    }
}

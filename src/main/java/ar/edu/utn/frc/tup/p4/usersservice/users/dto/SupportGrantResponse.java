package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/** Public representation of a support grant.
 *
 * @param id grant identifier
 * @param platformUserId platform account receiving the grant
 * @param organizationId organization granted for support
 * @param expiresAt grant expiry instant
 */
public record SupportGrantResponse(@JsonProperty("id") UUID id,
                                  @JsonProperty("platform_user_id") UUID platformUserId,
                                  @JsonProperty("organization_id") UUID organizationId,
                                  @JsonProperty("expires_at") Instant expiresAt) {

    /** Maps the persisted grant to its API representation. */
    public static SupportGrantResponse from(SupportGrant grant) {
        return new SupportGrantResponse(grant.getId(), grant.getPlatformUserId(),
                grant.getOrganizationId(), grant.getExpiresAt());
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Platform view of an organization and its initial administrator invitation.
 * @param id organization identifier
 * @param slug immutable organization slug
 * @param name organization display name
 * @param status organization lifecycle state
 * @param createdAt creation instant
 * @param updatedAt last update instant
 * @param allowedEmailDomains allowed email domains, empty for unrestricted registration
 * @param initialAdminInvitationId linked invitation identifier
 * @param initialAdminInvitation safe invitation metadata
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("slug") String slug,
        @JsonProperty("name") String name,
        @JsonProperty("status") Organization.Status status,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        @JsonProperty("allowed_email_domains") List<String> allowedEmailDomains,
        @JsonProperty("initial_admin_invitation_id") UUID initialAdminInvitationId,
        @JsonProperty("initial_admin_invitation") PlatformOrganizationInvitationResponse initialAdminInvitation) {


    /** Maps a persisted organization to its platform representation. */
    public static PlatformOrganizationResponse from(Organization organization, StaffInvitation invitation) {
        return new PlatformOrganizationResponse(organization.getId(), organization.getSlug(), organization.getName(),
                organization.getStatus(), organization.getCreatedAt(), organization.getUpdatedAt(),
                organization.getAllowedEmailDomains(),
                organization.getInitialAdminInvitationId(), PlatformOrganizationInvitationResponse.from(invitation));
    }
}

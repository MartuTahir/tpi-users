package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Platform view of an organization and its initial administrator invitation.
 * @param id organization identifier
 * @param slug immutable organization slug
 * @param name organization display name
 * @param displayName name shown on login, sidebar and topbar; equals name when none was set
 * @param logoUrl relative public path of the uploaded logo when there is one, else the external https logo URL
 * @param primaryColor optional hex brand color
 * @param status organization lifecycle state
 * @param createdAt creation instant
 * @param updatedAt last update instant
 * @param initialAdminInvitationId linked invitation identifier
 * @param initialAdminInvitation safe invitation metadata
 * @param allowedEmailDomains accepted signup domains, only on the single-organization read
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("slug") String slug,
        @JsonProperty("name") String name,
        @JsonProperty("display_name") String displayName,
        @JsonProperty("logo_url") String logoUrl,
        @JsonProperty("primary_color") String primaryColor,
        @JsonProperty("status") Organization.Status status,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        @JsonProperty("initial_admin_invitation_id") UUID initialAdminInvitationId,
        @JsonProperty("initial_admin_invitation") PlatformOrganizationInvitationResponse initialAdminInvitation,
        @JsonProperty("allowed_email_domains") @JsonInclude(JsonInclude.Include.NON_NULL)
        List<String> allowedEmailDomains) {

    /** Returns the same organization carrying its accepted signup domains.
     * @param domains the domains read from Backoffice
     * @return a copy with the domains set
     */
    public PlatformOrganizationResponse withAllowedEmailDomains(List<String> domains) {
        return new PlatformOrganizationResponse(id, slug, name, displayName, logoUrl, primaryColor, status,
                createdAt, updatedAt, initialAdminInvitationId, initialAdminInvitation, List.copyOf(domains));
    }


    /** Maps a persisted organization to its platform representation.
     * @param organization the organization
     * @param invitation its initial administrator invitation, or null
     * @param logoUrl the logo address to expose, already resolved by {@code OrganizationLogoUrls}
     * @return the platform representation
     */
    public static PlatformOrganizationResponse from(Organization organization, StaffInvitation invitation,
                                                    String logoUrl) {
        return new PlatformOrganizationResponse(organization.getId(), organization.getSlug(), organization.getName(),
                organization.getDisplayName(), logoUrl, organization.getPrimaryColor(),
                organization.getStatus(), organization.getCreatedAt(), organization.getUpdatedAt(),
                organization.getInitialAdminInvitationId(), PlatformOrganizationInvitationResponse.from(invitation), null);
    }
}

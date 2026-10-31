package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Organization-specific Git provider onboarding setting.
 *
 * @param organizationId organization the setting belongs to
 * @param gitLinkRequired whether students of that organization must link a Git provider
 */
public record OrganizationGitLinkSettingResponse(
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("git_link_required") boolean gitLinkRequired) { }

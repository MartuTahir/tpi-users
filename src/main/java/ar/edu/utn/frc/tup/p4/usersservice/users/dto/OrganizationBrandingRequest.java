package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Full replacement of an organization's branding; an absent field is cleared.
 * @param displayName login/sidebar/topbar name; null uses the organization name
 * @param logoUrl https logo URL, or null for none
 * @param primaryColor hex brand color, or null for none
 */
public record OrganizationBrandingRequest(
        @Size(max = OrganizationBranding.MAX_DISPLAY_NAME_LENGTH)
        @Pattern(regexp = OrganizationBranding.DISPLAY_NAME_PATTERN)
        @JsonProperty("display_name") String displayName,
        @Size(max = OrganizationBranding.MAX_LOGO_URL_LENGTH)
        @Pattern(regexp = OrganizationBranding.LOGO_URL_PATTERN)
        @JsonProperty("logo_url") String logoUrl,
        @Size(max = OrganizationBranding.MAX_COLOR_LENGTH)
        @Pattern(regexp = OrganizationBranding.COLOR_PATTERN)
        @JsonProperty("primary_color") String primaryColor) { }

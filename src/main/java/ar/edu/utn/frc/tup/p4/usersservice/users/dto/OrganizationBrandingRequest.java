package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Replacement of an organization's branding. {@code display_name} and {@code primary_color} are a full
 * replacement: an absent value is cleared. {@code logo_url} is NOT: it only carries an external logo, so an absent or
 * null value leaves the logo alone (neither an uploaded logo nor a previous external URL is touched), and a value
 * sets that URL and replaces any uploaded logo. Uploaded logos are changed and removed through
 * {@code PUT/DELETE .../logo}.
 * @param displayName login/sidebar/topbar name; null uses the organization name
 * @param logoUrl external https logo URL; absent or null keeps the current logo
 * @param primaryColor hex brand color, or null for none
 */
@SuppressWarnings("PMD.CommentSize")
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

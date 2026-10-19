package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Request to create or recover a platform-provisioned organization.
 * @param slug requested immutable slug
 * @param name requested organization name
 * @param initialAdminEmail first administrator mailbox
 * @param allowedEmailDomains domains accepted for new organization accounts
 * @param displayName optional login/sidebar/topbar name, defaults to the name
 * @param logoUrl optional https logo URL
 * @param primaryColor optional hex brand color
 */
// Field length constants and @param documentation keep the API contract explicit.
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationCreateRequest(
        @NotBlank @Pattern(regexp = "^[a-z0-9][a-z0-9-]{2,39}$")
        @JsonProperty("slug") String slug,
        @NotBlank @Size(max = MAX_NAME_LENGTH) @JsonProperty("name") String name,
        @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) @JsonProperty("initial_admin_email") String initialAdminEmail,
        @Size(max = EmailDomains.MAX_DOMAIN_COUNT) @JsonProperty("allowed_email_domains")
        List<@NotBlank @Size(max = EmailDomains.MAX_DOMAIN_LENGTH)
                @Pattern(regexp = EmailDomains.DOMAIN_PATTERN) String> allowedEmailDomains,
        @Size(max = OrganizationBranding.MAX_DISPLAY_NAME_LENGTH)
        @Pattern(regexp = OrganizationBranding.DISPLAY_NAME_PATTERN)
        @JsonProperty("display_name") String displayName,
        @Size(max = OrganizationBranding.MAX_LOGO_URL_LENGTH)
        @Pattern(regexp = OrganizationBranding.LOGO_URL_PATTERN)
        @JsonProperty("logo_url") String logoUrl,
        @Size(max = OrganizationBranding.MAX_COLOR_LENGTH)
        @Pattern(regexp = OrganizationBranding.COLOR_PATTERN)
        @JsonProperty("primary_color") String primaryColor) {

    /** Maximum organization name length. */
    static final int MAX_NAME_LENGTH = 160;
    /** Maximum e-mail length. */
    static final int MAX_EMAIL_LENGTH = 255;

}

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request to create or recover a platform-provisioned organization.
 * @param slug requested immutable slug
 * @param name requested organization name
 * @param initialAdminEmail first administrator mailbox
 */
// Field length constants and @param documentation keep the API contract explicit.
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationCreateRequest(
        @NotBlank @Pattern(regexp = "^[a-z0-9][a-z0-9-]{2,39}$")
        @JsonProperty("slug") String slug,
        @NotBlank @Size(max = MAX_NAME_LENGTH) @JsonProperty("name") String name,
        @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) @JsonProperty("initial_admin_email") String initialAdminEmail) {

    /** Maximum organization name length. */
    private static final int MAX_NAME_LENGTH = 160;
    /** Maximum e-mail length. */
    private static final int MAX_EMAIL_LENGTH = 255;

}

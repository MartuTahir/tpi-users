package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Student registration fields plus the organization selected in the entry URL.
 *
 * @param firstNames account holder’s first names
 * @param lastNames account holder’s last names
 * @param legajo student registration number
 * @param email account email address
 * @param password initial account password
 * @param invitationCode course invitation code
 * @param termsVersion version of the accepted terms
 * @param organizationSlug slug that selects the organization
 */
@SuppressWarnings("PMD.CommentSize")
public record OrganizationStudentRegistrationRequest(
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("last_names") String lastNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_LEGAJO) String legajo,
        @NotBlank @Email @Size(max = AccountFieldLimits.MAX_EMAIL) String email,
        @NotBlank String password,
        @NotBlank @JsonProperty("invitation_code") String invitationCode,
        @NotBlank @JsonProperty("terms_version") String termsVersion,
        @NotBlank @JsonProperty("organization_slug") String organizationSlug) { }

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Registration of an invited student. The e-mail never travels here: it is
 * fixed by the invitation token, so nobody can register an address the link
 * was not sent to.
 *
 * @param token the magic-link token
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param legajo the student number, unique across the whole history
 * @param password the initial password
 * @param termsVersion the accepted terms version
 * @param avatarKey key of an avatar uploaded against this token, or null
 * @param organizationSlug slug that selects the organization for registration
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationRegisterRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("last_names") String lastNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_LEGAJO) String legajo,
        @NotBlank String password,
        @NotBlank @JsonProperty("terms_version") String termsVersion,
        @JsonProperty("avatar_key") String avatarKey,
        @NotBlank @JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token
     * @param givenNames account holder’s first names
     * @param familyNames account holder’s last names
     * @param registrationNumber student registration number
     * @param initialPassword initial password
     * @param acceptedTermsVersion accepted terms version
     * @param uploadedAvatarKey avatar object key, if present
     */
    public InvitationRegisterRequest(String legacyToken, String givenNames, String familyNames,
                                     String registrationNumber, String initialPassword,
                                     String acceptedTermsVersion, String uploadedAvatarKey) {
        this(legacyToken, givenNames, familyNames, registrationNumber, initialPassword,
                acceptedTermsVersion, uploadedAvatarKey, null);
    }
}

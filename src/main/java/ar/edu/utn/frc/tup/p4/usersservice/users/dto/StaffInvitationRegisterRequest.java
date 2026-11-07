package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Staff account details plus the organization selected by the invitation URL.
 *
 * @param token staff invitation token
 * @param firstNames account holder’s first names
 * @param lastNames account holder’s last names
 * @param password initial password
 * @param passwordConfirmation confirmation of the initial password
 * @param termsVersion version of the accepted terms
 * @param organizationSlug slug that selects the organization; absent for a platform invitation
 * @param avatarKey optional key returned by the staff invitation avatar upload
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record StaffInvitationRegisterRequest(@NotBlank String token,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("last_names") String lastNames,
        @NotBlank String password,
        @NotBlank @JsonProperty("password_confirmation") String passwordConfirmation,
        @NotBlank @JsonProperty("terms_version") String termsVersion,
        @JsonProperty("organization_slug") String organizationSlug,
        @JsonProperty("avatar_key") String avatarKey) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token
     * @param givenNames account holder’s first names
     * @param familyNames account holder’s last names
     * @param initialPassword initial password
     * @param confirmedPassword confirmation of the initial password
     * @param acceptedTermsVersion accepted terms version
     */
    public StaffInvitationRegisterRequest(String legacyToken, String givenNames, String familyNames,
                                          String initialPassword, String confirmedPassword,
                                          String acceptedTermsVersion) {
        this(legacyToken, givenNames, familyNames, initialPassword, confirmedPassword, acceptedTermsVersion,
                null, null);
    }

    /** Platform request that carries an uploaded avatar.
     *
     * @param legacyToken invitation token
     * @param givenNames account holder’s first names
     * @param familyNames account holder’s last names
     * @param initialPassword initial password
     * @param confirmedPassword confirmation of the initial password
     * @param acceptedTermsVersion accepted terms version
     * @param uploadedAvatarKey key returned by the staff invitation avatar upload
     */
    public StaffInvitationRegisterRequest(String legacyToken, String givenNames, String familyNames,
                                          String initialPassword, String confirmedPassword,
                                          String acceptedTermsVersion, String uploadedAvatarKey) {
        this(legacyToken, givenNames, familyNames, initialPassword, confirmedPassword, acceptedTermsVersion,
                null, uploadedAvatarKey);
    }
}

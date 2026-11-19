package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

/** Verification code in a staff invitation flow.
 *
 * @param token staff invitation token
 * @param code code received by email
 * @param organizationSlug slug that selects the organization;
 *        absent for a platform invitation
 */
public record StaffInvitationVerifyOtpRequest(@NotBlank String token, @NotBlank String code,
        @com.fasterxml.jackson.annotation.JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token
     * @param legacyCode code received by email
     */
    public StaffInvitationVerifyOtpRequest(String legacyToken, String legacyCode) {
        this(legacyToken, legacyCode, null);
    }
}

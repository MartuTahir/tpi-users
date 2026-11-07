package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

/** Request for another code in a staff invitation flow.
 *
 * @param token staff invitation token
 * @param organizationSlug slug that selects the organization;
 *        absent for a platform invitation
 */
public record StaffInvitationResendOtpRequest(
        @NotBlank String token,
        @com.fasterxml.jackson.annotation.JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token
     */
    public StaffInvitationResendOtpRequest(String legacyToken) {
        this(legacyToken, null);
    }
}

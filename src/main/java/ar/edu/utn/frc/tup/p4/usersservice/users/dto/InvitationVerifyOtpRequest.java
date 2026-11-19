package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Verification of the 6-digit code sent after registration.
 *
 * @param token the magic-link token
 * @param code the code received by e-mail
 * @param organizationSlug slug that selects the organization for verification
 */
public record InvitationVerifyOtpRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank String code,
        @NotBlank @JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token from the URL fragment
     * @param legacyCode code received by email
     */
    public InvitationVerifyOtpRequest(String legacyToken, String legacyCode) {
        this(legacyToken, legacyCode, null);
    }
}

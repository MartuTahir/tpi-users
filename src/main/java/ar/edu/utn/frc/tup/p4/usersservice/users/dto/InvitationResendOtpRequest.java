package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Request of a new 6-digit code for a registration that stopped in
 * {@code PENDING_EMAIL}.
 *
 * @param token the magic-link token
 * @param organizationSlug slug that selects the organization for resend
 */
public record InvitationResendOtpRequest(@NotBlank @JsonProperty("token") String token,
                                         @NotBlank @JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token from the URL fragment
     */
    public InvitationResendOtpRequest(String legacyToken) {
        this(legacyToken, null);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of the invitation endpoints that only carry the magic-link token. The
 * explicit annotation documents the snake_case rule of every new HTTP DTO.
 *
 * @param token the token read from the URL fragment
 * @param organizationSlug slug that selects the organization for the invitation
 */
public record InvitationTokenRequest(@NotBlank @JsonProperty("token") String token,
                                     @NotBlank @JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token from the URL fragment
     */
    public InvitationTokenRequest(String legacyToken) {
        this(legacyToken, null);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/** Public metadata for the initial administrator invitation; the token is never returned.
 * @param id invitation identifier
 * @param email invited mailbox
 * @param role invited person role
 * @param state invitation state
 * @param expiresAt expiry instant
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationInvitationResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("email") String email,
        @JsonProperty("role") String role,
        @JsonProperty("state") String state,
        @JsonProperty("expires_at") Instant expiresAt) {


    /** Maps an invitation to safe platform response metadata. */
    public static PlatformOrganizationInvitationResponse from(StaffInvitation invitation) {
        return invitation == null ? null : new PlatformOrganizationInvitationResponse(invitation.getId(),
                invitation.getEmail(), invitation.getRole().name(), invitation.getState().name(),
                invitation.getExpiresAt());
    }
}

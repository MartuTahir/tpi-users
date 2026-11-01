package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A platform account invitation that has not been redeemed yet.
 *
 * @param id invitation identifier
 * @param email invited address
 * @param state invitation lifecycle state
 * @param packIds packs the account receives once it registers
 * @param expiresAt instant the link stops working
 * @param createdAt instant the invitation was issued
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record PlatformAccountInvitationResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("email") String email,
        @JsonProperty("state") String state,
        @JsonProperty("pack_ids") List<UUID> packIds,
        @JsonProperty("expires_at") Instant expiresAt,
        @JsonProperty("created_at") Instant createdAt) {
}

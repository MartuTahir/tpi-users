package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Row of the authorized-emails list.
 *
 * @param id the whitelist entry id
 * @param email the authorized email
 * @param role the role granted to that email
 * @param createdAt when the email was authorized
 */
public record WhitelistEntryResponse(String id, String email, Role role,
                                     @JsonProperty("created_at") Instant createdAt,
                                     InvitationMetadata invitation) {
    public WhitelistEntryResponse(String id, String email, Role role, Instant createdAt) {
        this(id, email, role, createdAt, null);
    }

    public record InvitationMetadata(String id, String state,
                                     @JsonProperty("expires_at") Instant expiresAt) { }
}

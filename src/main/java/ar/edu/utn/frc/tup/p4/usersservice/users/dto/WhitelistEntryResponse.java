package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * @param email authorized address
 * @param id whitelist entry identifier
 * @param role the role granted to that email
 * @param createdAt when the email was authorized
 * @param invitation current invitation metadata, or null when none is live
 */
public record WhitelistEntryResponse(String id, String email, Role role,
                                     @JsonProperty("created_at") Instant createdAt,
                                     InvitationMetadata invitation) {
    /**
     * Creates a response without invitation metadata.
     * @param entryId whitelist entry identifier
     * @param authorizedEmail authorized address
     * @param grantedRole granted role
     * @param authorizationCreatedAt authorization creation time
     */
    public WhitelistEntryResponse(String entryId, String authorizedEmail, Role grantedRole,
                                  Instant authorizationCreatedAt) {
        this(entryId, authorizedEmail, grantedRole, authorizationCreatedAt, null);
    }

    public record InvitationMetadata(String id, String state,
                                     @JsonProperty("expires_at") Instant expiresAt) { }
}

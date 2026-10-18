package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe list item for a platform account.
 *
 * @param id account identifier
 * @param firstNames account holder's first names
 * @param lastNames account holder's last names
 * @param email account email address
 * @param role account role label
 * @param status account state
 * @param organizationId organization identifier, null for platform accounts
 * @param createdAt account creation time
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformAccountResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("first_names") String firstNames,
        @JsonProperty("last_names") String lastNames,
        @JsonProperty("email") String email,
        @JsonProperty("role") String role,
        @JsonProperty("status") String status,
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("created_at") Instant createdAt) {

    /**
     * Builds a safe response from an account.
     *
     * @param user platform account
     * @return response without credential or session data
     */
    public static PlatformAccountResponse from(User user) {
        return new PlatformAccountResponse(user.getId(), user.getFirstNames(), user.getLastNames(), user.getEmail(),
                user.getRole().name(), user.getAccountStatus().name(), user.getOrganizationId(), user.getCreatedAt());
    }
}

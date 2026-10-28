package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * One-time creation response for a platform account.
 *
 * @param id created account identifier
 * @param email account email address
 * @param temporaryPassword generated one-time temporary password
 * @param mustChangePassword indicates that the account must set a new password
 */
public record PlatformAccountCreateResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("email") String email,
        @JsonProperty("temporary_password") String temporaryPassword,
        @JsonProperty("must_change_password") boolean mustChangePassword) { }

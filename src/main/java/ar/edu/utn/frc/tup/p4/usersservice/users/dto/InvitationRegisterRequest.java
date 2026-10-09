package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Registration of an invited student. The e-mail never travels here: it is
 * fixed by the invitation token, so nobody can register an address the link
 * was not sent to.
 *
 * @param token the magic-link token
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param legajo the student number, unique across the whole history
 * @param password the initial password
 * @param termsVersion the accepted terms version
 * @param avatarKey key of an avatar uploaded against this token, or null
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationRegisterRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank @JsonProperty("first_names") String firstNames,
        @NotBlank @JsonProperty("last_names") String lastNames,
        @NotBlank String legajo,
        @NotBlank String password,
        @NotBlank @JsonProperty("terms_version") String termsVersion,
        @JsonProperty("avatar_key") String avatarKey) {
}

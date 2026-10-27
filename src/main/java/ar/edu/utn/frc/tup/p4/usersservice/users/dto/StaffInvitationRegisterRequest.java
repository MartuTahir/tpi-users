package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Registration of an invited staff member.
 *
 * @param token the magic-link token
 * @param firstNames the given names
 * @param lastNames the family names
 * @param password the chosen password
 * @param passwordConfirmation the password again
 * @param termsVersion the terms version the person accepted
 * @param avatarKey optional key returned by the staff invitation avatar upload
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record StaffInvitationRegisterRequest(@NotBlank String token,
        @NotBlank @JsonProperty("first_names") String firstNames,
        @NotBlank @JsonProperty("last_names") String lastNames,
        @NotBlank String password,
        @NotBlank @JsonProperty("password_confirmation") String passwordConfirmation,
        @NotBlank @JsonProperty("terms_version") String termsVersion,
        @JsonProperty("avatar_key") String avatarKey) { }

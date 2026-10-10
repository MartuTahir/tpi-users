package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record StaffInvitationRegisterRequest(@NotBlank String token,
        @NotBlank @JsonProperty("first_names") String firstNames,
        @NotBlank @JsonProperty("last_names") String lastNames,
        @NotBlank String password,
        @NotBlank @JsonProperty("password_confirmation") String passwordConfirmation,
        @NotBlank @JsonProperty("terms_version") String termsVersion) { }

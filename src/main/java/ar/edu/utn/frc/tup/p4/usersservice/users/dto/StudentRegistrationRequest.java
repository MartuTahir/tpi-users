package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StudentRegistrationRequest(
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("last_names") String lastNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_LEGAJO) String legajo,
        @NotBlank @Email @Size(max = AccountFieldLimits.MAX_EMAIL) String email,
        @NotBlank String password,
        @NotBlank @JsonProperty("invitation_code") String invitationCode,
        @NotBlank @JsonProperty("terms_version") String termsVersion) { }

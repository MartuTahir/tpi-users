package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record StudentRegistrationRequest(@NotBlank @JsonProperty("first_names") String firstNames,
                                    @NotBlank @JsonProperty("last_names") String lastNames,
                                    @NotBlank String legajo, @NotBlank @Email String email,
                                    @NotBlank String password,
                                    @NotBlank @JsonProperty("invitation_code") String invitationCode,
                                    @NotBlank @JsonProperty("terms_version") String termsVersion) { }

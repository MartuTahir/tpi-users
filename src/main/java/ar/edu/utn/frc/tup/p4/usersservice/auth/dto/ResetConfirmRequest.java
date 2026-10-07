package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record ResetConfirmRequest(@NotBlank String token,
                                  @NotBlank @JsonProperty("new_password") String newPassword) { }

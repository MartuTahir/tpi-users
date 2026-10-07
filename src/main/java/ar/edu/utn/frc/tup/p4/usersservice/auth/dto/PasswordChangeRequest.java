package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record PasswordChangeRequest(@NotBlank @JsonProperty("current_password") String currentPassword,
                                    @NotBlank @JsonProperty("new_password") String newPassword) { }

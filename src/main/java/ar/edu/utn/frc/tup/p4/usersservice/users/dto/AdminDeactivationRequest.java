package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * RF-ROL-06: `usernameConfirmation` is the written confirmation.
 *
 * @param password the acting admin's current password
 * @param twoFactorCode the acting admin's 2FA code
 * @param usernameConfirmation the target account email, typed to confirm
 */
public record AdminDeactivationRequest(@NotBlank String password,
                                       @NotBlank @JsonProperty("two_factor_code") String twoFactorCode,
                                       @NotBlank @JsonProperty("username_confirmation") String usernameConfirmation) { }

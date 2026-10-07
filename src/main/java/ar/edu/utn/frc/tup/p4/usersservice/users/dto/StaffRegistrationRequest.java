package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Shared shape for the two whitelist-gated self-registration routes.
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param password the initial password
 * @param termsVersion the accepted terms version
 */
public record StaffRegistrationRequest(@NotBlank @JsonProperty("first_names") String firstNames,
                                      @NotBlank @JsonProperty("last_names") String lastNames,
                                      @NotBlank @Email String email, @NotBlank String password,
                                      @NotBlank @JsonProperty("terms_version") String termsVersion) { }

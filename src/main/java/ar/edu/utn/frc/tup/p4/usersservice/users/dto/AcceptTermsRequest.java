package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /me/terms/accept}.
 *
 * @param termsVersion the version being accepted; must be the live one
 */
public record AcceptTermsRequest(@NotBlank @JsonProperty("terms_version") String termsVersion) {
}

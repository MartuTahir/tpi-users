package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Signs in with a Google account that is already linked to an account.
 *
 * @param credential the ID token Google returned to the client
 */
public record GoogleLoginRequest(@NotBlank @Size(max = GoogleIdentityVerifier.MAX_CREDENTIAL_LENGTH) String credential) {
}

package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Asks to link a Google account to the signed-in account.
 *
 * @param credential        the ID token Google returned to the client
 * @param acceptReplacement whether the person accepts that the current backup address is replaced
 *                          by the Google address
 */
@SuppressWarnings("PMD.CommentSize")
public record GoogleLinkRequest(
        @NotBlank @Size(max = GoogleIdentityVerifier.MAX_CREDENTIAL_LENGTH) String credential,
        @JsonProperty("accept_replacement") Boolean acceptReplacement) {

    /**
     * Whether the person accepted the replacement.
     *
     * @return {@code true} only when the flag was sent as true
     */
    public boolean replacementAccepted() {
        return Boolean.TRUE.equals(acceptReplacement);
    }
}

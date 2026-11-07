package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Asks to store a backup address.
 *
 * @param email             the backup address (any domain)
 * @param acceptGoogleUnlink whether the person accepts that a different address unlinks the Google
 *                           account; ignored when the address is Google's own or none is linked
 */
@SuppressWarnings("PMD.CommentSize")
public record SecondaryEmailRequest(@NotBlank @Email String email,
                                    @JsonProperty("accept_google_unlink") Boolean acceptGoogleUnlink) {

    /**
     * Whether the person accepted that Google is unlinked.
     *
     * @return {@code true} only when the flag was sent as true
     */
    public boolean unlinkAccepted() {
        return Boolean.TRUE.equals(acceptGoogleUnlink);
    }
}

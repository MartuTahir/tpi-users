package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * What {@code POST /me/google-link} did. The wire value is the lowercase token
 * the screen branches on.
 */
@SuppressWarnings("PMD.CommentSize")
public enum GoogleLinkResult {
    /** A code was sent to the institutional mailbox. The Google account is not linked yet. */
    CODE_REQUIRED("code_required");

    /** Lowercase token written on the wire. */
    private final String value;

    GoogleLinkResult(String token) {
        this.value = token;
    }

    /**
     * @return the lowercase token written on the wire
     */
    @JsonValue
    public String wire() {
        return value;
    }
}

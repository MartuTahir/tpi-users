package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * What {@code POST /me/secondary-email} did. The wire value is the lowercase
 * token the screen branches on.
 */
public enum SecondaryEmailRequestResult {
    /** The verified backup is already that address. Nothing was sent. */
    UNCHANGED("unchanged"),
    /** The same unverified address was saved again, so the link was resent. */
    VERIFICATION_RESENT("verification_resent"),
    /** A code was sent to the institutional mailbox. The address is not saved yet. */
    CODE_REQUIRED("code_required");

    /** Lowercase token written on the wire. */
    private final String value;

    SecondaryEmailRequestResult(String token) {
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

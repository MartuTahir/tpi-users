package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The response received by the client after login or refresh. It never contains
 * tokens: they travel in the HttpOnly fu_at/fu_rt cookies (SessionCookieService),
 * deliberately hidden from JavaScript. expiresIn is the only value the frontend
 * still needs for the proactive refresh timer.
 *
 * @param expiresIn access token lifetime in seconds, used by the frontend timer
 * @param trustedDevice DEC-55: on a login, whether this browser is now (or already was) a
 *                      trusted device; absent on refresh and Google sign-in
 */
@SuppressWarnings("PMD.CommentSize")
public record SessionResponse(@JsonProperty("expires_in") long expiresIn,
                              @JsonProperty("trusted_device") @JsonInclude(JsonInclude.Include.NON_NULL)
                              Boolean trustedDevice) {

    /**
     * Builds the client-facing session response from the issued tokens.
     *
     * @param tokens the freshly issued token response
     * @return the session response with the access token lifetime
     */
    public static SessionResponse from(TokenResponse tokens) {
        return new SessionResponse(tokens.expiresIn(), null);
    }

    /**
     * Builds the response of a login that may involve a trusted device.
     *
     * @param tokens the freshly issued token response
     * @param trusted whether the browser is a trusted device after this login
     * @return the session response with {@code trusted_device}
     */
    public static SessionResponse from(TokenResponse tokens, boolean trusted) {
        return new SessionResponse(tokens.expiresIn(), trusted);
    }
}

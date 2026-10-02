package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The response received by the client after login or refresh. It never contains
 * tokens: they travel in the HttpOnly fu_at/fu_rt cookies (SessionCookieService),
 * deliberately hidden from JavaScript. expiresIn is the only value the frontend
 * still needs for the proactive refresh timer.
 *
 * @param expiresIn access token lifetime in seconds, used by the frontend timer
 */
public record SessionResponse(@JsonProperty("expires_in") long expiresIn) {

    /**
     * Builds the client-facing session response from the issued tokens.
     *
     * @param tokens the freshly issued token response
     * @return the session response with the access token lifetime
     */
    public static SessionResponse from(TokenResponse tokens) {
        return new SessionResponse(tokens.expiresIn());
    }
}

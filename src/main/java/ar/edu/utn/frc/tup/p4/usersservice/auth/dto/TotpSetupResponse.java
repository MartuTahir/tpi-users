package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What the setup hands to the client, once: the secret to type by hand and the
 * URI to draw as a QR. Never repeated by any other endpoint.
 *
 * @param secret the secret, Base32 encoded
 * @param otpauthUri the {@code otpauth://} URI an authenticator app reads
 */
public record TotpSetupResponse(
        String secret,
        @JsonProperty("otpauth_uri") String otpauthUri) {

    /**
     * Hides the secret: the framework logs the objects it writes at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "TotpSetupResponse[redacted]";
    }
}

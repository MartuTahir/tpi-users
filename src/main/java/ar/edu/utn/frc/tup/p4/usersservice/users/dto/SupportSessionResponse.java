package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Response with the support access lifetime.
 * The token travels in the cookie.
 *
 * @param expiresIn effective support access lifetime in seconds
 */
public record SupportSessionResponse(@JsonProperty("expires_in") long expiresIn) { }

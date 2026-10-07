package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Response payload containing the OAuth authorization URL.
 *
 * @param authorizationUrl URL where the browser is redirected for consent
 */
public record GitLinkStartResponse(@JsonProperty("authorization_url") String authorizationUrl) { }

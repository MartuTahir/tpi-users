package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Response payload containing the OAuth authorization URL.
 *
 * @param authorizationUrl URL where the browser is redirected for consent
 */
public record GitLinkStartResponse(String authorizationUrl) { }

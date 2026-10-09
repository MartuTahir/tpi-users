package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Outcome of asking to link a Google account.
 *
 * @param result what the service did
 */
public record GoogleLinkResponse(GoogleLinkResult result) {
}

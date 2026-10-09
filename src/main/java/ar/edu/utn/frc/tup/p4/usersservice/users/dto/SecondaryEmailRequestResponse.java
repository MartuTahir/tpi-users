package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Outcome of asking to store a backup address.
 *
 * @param result what the service did
 */
public record SecondaryEmailRequestResponse(SecondaryEmailRequestResult result) {
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

/**
 * A fetched integer parameter and the version it came from.
 *
 * @param value the integer Backoffice answered
 * @param version the parameter version
 */
public record IntegerParameterValue(int value, int version) {
}

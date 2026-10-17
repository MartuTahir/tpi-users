package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import java.util.List;

/**
 * A fetched or cached parameter value: the normalized institutional domains and
 * the parameter version they came from.
 *
 * @param domains normalized institutional domains
 * @param version the parameter version
 */
public record ParameterValue(List<String> domains, int version) {
}

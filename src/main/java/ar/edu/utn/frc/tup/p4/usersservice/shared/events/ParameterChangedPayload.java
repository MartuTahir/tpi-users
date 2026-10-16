package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * GLOBAL_CONFIGURATION_CHANGED payload from Backoffice; the wire is snake_case.
 *
 * @param paramKey the changed parameter key
 * @param value the new value, a JSON node
 * @param version the parameter version; null before tpi-backoffice#186
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ParameterChangedPayload(String paramKey, JsonNode value, Integer version) {
}

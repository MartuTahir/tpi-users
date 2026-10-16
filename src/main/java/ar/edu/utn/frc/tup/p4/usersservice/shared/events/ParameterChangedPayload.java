package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * GLOBAL_CONFIGURATION_CHANGED payload from Backoffice; the wire is snake_case.
 * Only the key is read: the value comes from the authenticated Backoffice read.
 *
 * @param paramKey the changed parameter key
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ParameterChangedPayload(String paramKey) {
}

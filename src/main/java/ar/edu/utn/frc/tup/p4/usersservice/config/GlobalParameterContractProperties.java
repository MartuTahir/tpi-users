package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Configurable contract for the Backoffice parameter-change event consumed
 * from {@code administration.events}. The event is only a hint, so its
 * producer and envelope version are not checked: both can be forged anyway.
 *
 * @param eventType the expected event type
 */
@ConfigurationProperties(prefix = "users.kafka.global-parameters")
public record GlobalParameterContractProperties(@Name("event-type") String eventType) {
}

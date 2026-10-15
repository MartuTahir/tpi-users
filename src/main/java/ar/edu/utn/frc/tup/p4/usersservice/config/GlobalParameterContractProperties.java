package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Configurable contract for the Backoffice parameter-change event consumed
 * from {@code administration.events}.
 *
 * @param eventType the expected event type
 * @param eventVersion the expected envelope schema version
 * @param producer the expected producer name
 */
@ConfigurationProperties(prefix = "users.kafka.global-parameters")
public record GlobalParameterContractProperties(
        @Name("event-type") String eventType,
        @Name("event-version") int eventVersion,
        String producer) {
}

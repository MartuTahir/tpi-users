package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;

/**
 * Derives the mapper that reads and writes Kafka envelopes and payloads.
 * The platform Kafka contract fixes snake_case on the wire (envelope and
 * payload), while the HTTP mapper keeps its own naming. The copy inherits the
 * modules and features of the application mapper, so only the naming strategy
 * differs and the HTTP mapper is never touched.
 */
public final class KafkaEventMapper {

    private KafkaEventMapper() {
    }

    /**
     * @param base the application mapper
     * @return an independent copy that uses snake_case property names
     */
    public static ObjectMapper snakeCase(ObjectMapper base) {
        return base.copy().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    }
}

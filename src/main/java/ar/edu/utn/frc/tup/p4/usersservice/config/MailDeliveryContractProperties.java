package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Contract for the mail delivery result consumed from Notifications (E5).
 * @param eventType the expected event type (E5)
 * @param eventVersion the expected event version
 * @param producer the expected producer name
 */
@ConfigurationProperties(prefix = "users.kafka.mail-delivery")
public record MailDeliveryContractProperties(
        @Name("event-type") String eventType,
        @Name("event-version") int eventVersion,
        String producer) {

    /** Lowest contract version this service can process. */
    private static final int MIN_EVENT_VERSION = 1;

    /**
     * Fails the startup, naming the property, on a contract that could never
     * match a real result.
     */
    public MailDeliveryContractProperties {
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("users.kafka.mail-delivery.event-type must not be blank");
        }
        if (eventVersion < MIN_EVENT_VERSION) {
            throw new IllegalArgumentException("users.kafka.mail-delivery.event-version must be positive");
        }
        if (producer == null || producer.isBlank()) {
            throw new IllegalArgumentException("users.kafka.mail-delivery.producer must not be blank");
        }
    }
}

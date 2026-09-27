package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Domain-oriented Kafka topic catalogue.
 * @param userEvents topic this service publishes user lifecycle events to
 * @param notificationEvents topic this service publishes outgoing mail to
 * @param identityAuditEvents topic this service publishes identity audit events to
 * @param courseEvents topic this service consumes course validation from
 */
@ConfigurationProperties(prefix = "users.kafka.topics")
public record KafkaTopicsProperties(
        @Name("user-events") String userEvents,
        @Name("notification-events") String notificationEvents,
        @Name("identity-audit-events") String identityAuditEvents,
        @Name("courses-events") String courseEvents) {
}

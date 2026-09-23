package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Renders complete emails and writes their events to the transactional outbox.
 */
@Component
public class NotificationEventPublisher {

    /** Renders e-mails from templates. */
    private final EmailTemplateService templates;
    /** Writes notification events to the transactional outbox. */
    private final AccountEventPublisher outbox;
    /** Kafka topic names used when publishing notification events. */
    private final KafkaTopicsProperties topics;

    /**
     * A fully rendered e-mail, ready to be sent.
     *
     * @param to recipient address
     * @param subject rendered subject line
     * @param html rendered HTML body
     */
    public record EmailPayload(String to, String subject, String html) {
        /**
         * Rejects a payload with any missing part.
         *
         * @param to recipient address
         * @param subject rendered subject line
         * @param html rendered HTML body
         */
        public EmailPayload {
            Objects.requireNonNull(to, "to is required");
            Objects.requireNonNull(subject, "subject is required");
            Objects.requireNonNull(html, "html is required");
        }
    }

    /**
     * @param emailTemplateService renders e-mails from templates
     * @param accountEventPublisher writes notification events to the outbox
     * @param kafkaTopicsProperties Kafka topic names for notification events
     */
    public NotificationEventPublisher(
            EmailTemplateService emailTemplateService,
            AccountEventPublisher accountEventPublisher,
            KafkaTopicsProperties kafkaTopicsProperties) {
        this.templates = emailTemplateService;
        this.outbox = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
    }

    /**
     * Renders {@code type} and writes it to the outbox for {@code userId}.
     *
     * @param type email type to render
     * @param userId user the notification belongs to
     * @param to recipient address
     * @param variables template variables
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(EmailType type, UUID userId, String to, Map<String, Object> variables) {
        var renderedEmail = templates.render(type, variables);
        outbox.publish(
                topics.notificationEvents(),
                userId.toString(),
                type.eventType(),
                1,
                "user",
                userId,
                new EmailPayload(to, renderedEmail.subject(), renderedEmail.html()));
    }
}

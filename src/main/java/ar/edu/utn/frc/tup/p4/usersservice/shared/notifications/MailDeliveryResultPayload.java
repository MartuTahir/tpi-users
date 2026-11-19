package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import java.time.Instant;
import java.util.UUID;

/**
 * E5, the delivery result Notifications publishes for one mail request, on
 * {@code notifications.events} in the topic's snake_case wire.
 *
 * @param mailEventId the E4 {@code event_id} this result answers
 * @param correlationId the correlation Users sent in E4, informational only
 * @param recipient address the mail was sent to
 * @param occurredAt moment the provider reported the outcome
 * @param status {@code SENT}, {@code FAILED} or {@code BOUNCED}
 * @param reason provider reason, nullable
 */
// 6 components: checkstyle requires one @param per component, which exceeds
// PMD's javadoc line cap.
@SuppressWarnings("PMD.CommentSize")
public record MailDeliveryResultPayload(
        UUID mailEventId,
        String correlationId,
        String recipient,
        Instant occurredAt,
        String status,
        String reason) {
}

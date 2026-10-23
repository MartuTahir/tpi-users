package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.MailDeliveryResultPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Applies one delivery result (E5) to the invitation token its mail carries.
 * The claim on the event id makes it at-most-once: a redelivery returns before
 * touching Redis, so it changes neither the state nor the audit trail. The claim
 * and the Redis write share a transaction, so a Redis failure rolls the claim
 * back and Kafka retries instead of losing the result.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past 6 lines.
@Service
public class InvitationDeliveryService {

    /** Logs applied results; never a token, a link or an address (rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationDeliveryService.class);

    /** E5, as validated by the listener and recorded with the claim. */
    private static final String EVENT_TYPE = "MAIL_DELIVERY_RESULT";

    /** Idempotency guard: records every processed event id (DEC-13). */
    private final ProcessedEventRepository processedEvents;

    /** Applies the result to the token, joined by the mail-request event id. */
    private final InvitationTokenService tokens;

    /**
     * @param processedEventRepository idempotency guard (DEC-13)
     * @param invitationTokenService token state and delivery transitions
     */
    public InvitationDeliveryService(ProcessedEventRepository processedEventRepository,
                                     InvitationTokenService invitationTokenService) {
        this.processedEvents = processedEventRepository;
        this.tokens = invitationTokenService;
    }

    /**
     * Applies a validated result exactly once. The listener already enforced
     * every contract field, so the status can be parsed here without a
     * defensive branch.
     *
     * @param eventId identifier of the E5 event, for idempotency
     * @param result the validated payload
     */
    @Transactional
    public void handle(UUID eventId, MailDeliveryResultPayload result) {
        if (!processedEvents.claim(eventId.toString(), EVENT_TYPE)) {
            LOG.debug("KAFKA_EVENT_DUPLICATE eventId={}", eventId);
            return;
        }
        InvitationDeliveryOutcome outcome = tokens.applyDelivery(result.mailEventId(),
                InvitationDeliveryStatus.valueOf(result.status()),
                result.occurredAt(), result.reason(), result.recipient());
        if (outcome == InvitationDeliveryOutcome.APPLIED) {
            LOG.info("MAIL_DELIVERY_RESULT_APPLIED eventId={} mailEventId={} status={}",
                    eventId, result.mailEventId(), result.status());
        } else {
            LOG.debug("MAIL_DELIVERY_RESULT_DISCARDED eventId={} mailEventId={} status={} outcome={}",
                    eventId, result.mailEventId(), result.status(), outcome);
        }
    }
}

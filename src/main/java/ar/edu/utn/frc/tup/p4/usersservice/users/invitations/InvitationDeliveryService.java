package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.MailDeliveryContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.MailDeliveryResultPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Applies one delivery result (E5) to the invitation token its mail carries.
 * A result for a mail this service never queued returns before the claim: the
 * shared topic also carries every other service's mail results. The claim on
 * the event id then makes the applied result at-most-once: a redelivery
 * returns before touching Redis, so it changes neither the state nor the claim
 * row.
 *
 * <p>The claim is a MySQL row and the token lives in Redis, which does not
 * join that transaction: a Redis failure before the commit rolls the claim
 * back, so Kafka redelivers, but a commit failure after the Redis write leaves
 * the token updated. That is safe because the update is monotone and
 * idempotent, so the redelivery finds nothing left to apply.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past 6 lines.
@Service
public class InvitationDeliveryService {

    /** Logs applied results; never a token, a link or an address (rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationDeliveryService.class);

    /** Idempotency guard: records every processed event id (DEC-13). */
    private final ProcessedEventRepository processedEvents;

    /** Applies the result to the token, joined by the mail-request event id. */
    private final InvitationTokenService tokens;

    /** Type recorded with the claim; the listener matches the same configured value. */
    private final String eventType;

    /**
     * @param processedEventRepository idempotency guard (DEC-13)
     * @param invitationTokenService token state and delivery transitions
     * @param contract expected delivery-result contract
     */
    public InvitationDeliveryService(ProcessedEventRepository processedEventRepository,
                                     InvitationTokenService invitationTokenService,
                                     MailDeliveryContractProperties contract) {
        this.processedEvents = processedEventRepository;
        this.tokens = invitationTokenService;
        this.eventType = contract.eventType();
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
        if (!tokens.knowsMail(result.mailEventId())) {
            // notifications.events carries every service's mail results. A
            // claim for a mail this service never queued would only grow
            // processed_events: there is nothing to apply.
            LOG.debug("MAIL_DELIVERY_RESULT_FOREIGN eventId={} mailEventId={}",
                    eventId, result.mailEventId());
            return;
        }
        if (!processedEvents.claim(eventId.toString(), eventType)) {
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

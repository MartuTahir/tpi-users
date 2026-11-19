package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.AlertRecipient;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.time.Instant;

/** Mandatory emergency commits using the existing audit outbox. */
@Component
// Seven required constructor tags exceed the six-line comment cap.
@SuppressWarnings("PMD.CommentSize")
public final class AdminEmergencyAudit {

    /** Fixed-cardinality visibility for requests not admitted to durable recovery work. */
    public enum TransientRejection {
        /** No attributable password proof. */
        MISSING_PASSWORD_CHALLENGE,
        /** Challenge storage is unreadable or contains invalid ownership data. */
        CHALLENGE_LOOKUP_FAILURE,
        /** The existing account budget refused the request or could not be checked. */
        LOGIN_BUDGET_REJECTED,
        /** The challenge belongs to an account that does not hold the ADMIN role. */
        NOT_AN_ADMINISTRATOR
    }

    /** Existing durable audit publisher. */
    private final AccountEventPublisher publisher;
    /** Existing audit topic configuration. */
    private final KafkaTopicsProperties topics;
    /** Security evidence commits before Redis session creation. */
    private final TransactionTemplate transaction;
    /** Existing transactional mail-intent publisher. */
    private final NotificationEventPublisher mail;
    /** Existing mailbox constraints, without logging rejected addresses. */
    private final Validator validator;
    /** Off until the dedicated Notifications catalog contract is deployed. */
    private final boolean notificationsEnabled;
    /** Three in-memory counters, never keyed by request or account identifiers. */
    private final Map<TransientRejection, Counter> telemetry = new EnumMap<>(TransientRejection.class);

    /**
     * @param events audit publisher
     * @param topicProperties topics
     * @param manager SQL transactions
     * @param registry metrics
     * @param notificationPublisher mail intents
     * @param mailboxValidator mailbox constraints
     * @param enabled activation gate
     */
    public AdminEmergencyAudit(AccountEventPublisher events, KafkaTopicsProperties topicProperties,
            PlatformTransactionManager manager, MeterRegistry registry, NotificationEventPublisher notificationPublisher,
            Validator mailboxValidator,
            @Value("${users.admin-emergency-recovery.notifications-enabled:false}") boolean enabled) {
        this.publisher = events;
        this.topics = topicProperties;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.mail = notificationPublisher;
        this.validator = mailboxValidator;
        this.notificationsEnabled = enabled;
        for (TransientRejection reason : TransientRejection.values()) {
            telemetry.put(reason, registry.counter("users.auth.emergency.rejections", "reason", reason.name()));
        }
    }

    /**
     * Counts pre-admission failures without SQL, logs or untrusted labels.
     * @param reason fixed security category
     */
    public void observeRejection(TransientRejection reason) {
        telemetry.get(reason).increment();
    }

    /**
     * Commits an operation and its evidence independently of the login transaction.
     * @param action credential mutation and mandatory evidence
     * @param <T> operation result
     * @return the result only after SQL commit
     */
    public <T> T commit(TransactionCallback<T> action) {
        return transaction.execute(action);
    }

    /**
     * Queues mail intents and mandatory USED evidence in the current transaction.
     * @param userId recovered administrator
     * @param reference credential-free recovery reference
     * @param occurredAt consumption time
     * @param organizationId trusted organization scope, or null for platform accounts
     * @param candidates other eligible accounts from the users boundary
     */
    public void used(UUID userId, UUID reference, Instant occurredAt, UUID organizationId,
                     List<AlertRecipient> candidates) {
        var recipients = candidates.stream().filter(recipient -> validator.validate(recipient).isEmpty()).toList();
        String alertStatus = recipients.isEmpty() ? "NO_ELIGIBLE_RECIPIENTS" : "DELIVERY_DISABLED";
        if (notificationsEnabled && !recipients.isEmpty()) {
            Map<String, Object> variables = Map.of("adminId", userId.toString(),
                    "recoveryReference", reference.toString(), "occurredAt", occurredAt.toString());
            for (AlertRecipient recipient : recipients) {
                mail.send(EmailType.ADMIN_MFA_EMERGENCY_USED, "user", recipient.userId(), organizationId,
                        reference.toString(), recipient.email(), variables);
            }
            alertStatus = "OUTBOX_QUEUED";
        }
        write(userId, "ADMIN_MFA_EMERGENCY_USED", Map.of("recovery_reference", reference,
                "occurred_at", occurredAt, "method", "PASSWORD_PLUS_EMERGENCY_CODE",
                "recipient_ids", recipients.stream().map(AlertRecipient::userId).toList(), "alert_status", alertStatus));
    }

    /**
     * Writes credential-free security evidence within the current SQL transaction.
     * @param userId attributable recovery account
     * @param eventType security event
     * @param payload credential-free metadata
     */
    public void write(UUID userId, String eventType, Map<String, Object> payload) {
        Map<String, Object> evidence = new HashMap<>(payload);
        evidence.put("user_id", userId);
        publisher.publish(topics.identityAuditEvents(), userId.toString(), eventType, 1,
                publisher.userAuditSource(userId), evidence);
    }
}

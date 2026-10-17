package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionAuditRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.util.UUID;

/**
 * Writes, in the very transaction of a change, the audit line and the
 * {@code PERMISSIONS_CHANGED} event for the outbox. A rolled-back change
 * leaves neither; a committed one cannot lose them.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Component
public class PermissionChangeRecorder {

    /** Aggregate category of a change to one account. */
    private static final String USER_AGGREGATE = "user";

    /** Aggregate category of a change to a pack. */
    private static final String PACK_AGGREGATE = "permission_pack";

    /** Writes events to the outbox. */
    private final AccountEventPublisher events;

    /** Where the audit lines go. */
    private final PermissionAuditRepository audit;

    /** Topic names. */
    private final KafkaTopicsProperties topics;

    /** Version of the account after the change. */
    private final AccessVersionService versions;

    /** Source of the change instant. */
    private final Clock clock;

    /**
     * What a service reads from the event. It never carries permissions: the
     * service drops what it cached and asks again.
     *
     * @param scope user or pack
     * @param userId the account, for a change to one account
     * @param packId the pack, for a change to a pack
     * @param organizationId the organization concerned
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Payload(String scope, String userId, String packId, String organizationId) {
    }

    /**
     * Creates the recorder.
     *
     * @param eventPublisher writes events to the outbox
     * @param auditRepository where the audit lines go
     * @param topicNames topic names
     * @param versionService version of the account after the change
     * @param timeSource source of the change instant
     */
    public PermissionChangeRecorder(AccountEventPublisher eventPublisher, PermissionAuditRepository auditRepository,
                                    KafkaTopicsProperties topicNames, AccessVersionService versionService,
                                    Clock timeSource) {
        this.events = eventPublisher;
        this.audit = auditRepository;
        this.topics = topicNames;
        this.versions = versionService;
        this.clock = timeSource;
    }

    /**
     * Records a change just before its transaction commits.
     *
     * @param change what changed
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void record(AccessChanged change) {
        boolean user = change.scope() == AccessChanged.Scope.USER;
        Long version = user ? versions.current(change.userId()) : null;
        audit.save(PermissionAuditEntry.of(change, version, MDCTraceContext.traceparent(),
                MDCTraceContext.requestId(), clock.instant()));
        UUID aggregateId = user ? change.userId() : change.packId();
        events.publish(topics.usersEvents(), aggregateId.toString(), "PERMISSIONS_CHANGED", 1,
                new AccountEventPublisher.EventSource(user ? USER_AGGREGATE : PACK_AGGREGATE, aggregateId,
                        change.organizationId()),
                new Payload(user ? "user" : "pack", user ? change.userId().toString() : null,
                        user ? null : change.packId().toString(),
                        change.organizationId() == null ? null : change.organizationId().toString()));
    }
}

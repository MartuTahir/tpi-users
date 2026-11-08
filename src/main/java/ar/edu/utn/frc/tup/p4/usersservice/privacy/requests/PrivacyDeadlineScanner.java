package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyNotifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.JobLease;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reminders and overdue handling, every few minutes and on one instance at a
 * time. Past the warning date the resolvers get a reminder; past the deadline
 * the request is flagged overdue (it stays open, with the same tier), the
 * resolvers get an urgent task, the person is told they may complain to the
 * AAIP, and the platform only gets an anonymous governance entry.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Component
@ConditionalOnProperty(prefix = "users.privacy.deadline-scan", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class PrivacyDeadlineScanner {

    /** What a scan did.
     * @param warned how many reminders went out
     * @param expired how many requests were flagged overdue
     */
    public record Result(int warned, int expired) { }

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** Lifecycle helpers (resolvers of a request). */
    private final DataRequestService lifecycle;

    /** Notices to the person. */
    private final PrivacyNotifier notifier;

    /** Tasks for admins. */
    private final PrivacyTaskService tasks;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** One instance at a time. */
    private final JobLease lease;

    /** Runs a scan in a transaction. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param repository    stored requests
     * @param lifecycleService lifecycle helpers
     * @param notice        notices to the person
     * @param taskService   tasks for admins
     * @param publisher     events
     * @param auditService  audit chains
     * @param jobLease      one instance at a time
     * @param transactions  transaction manager
     * @param timeSource    clock
     */
    public PrivacyDeadlineScanner(DataRequestRepository repository,
                                  DataRequestService lifecycleService, PrivacyNotifier notice,
                                  PrivacyTaskService taskService, PrivacyEventPublisher publisher,
                                  PrivacyAuditService auditService,
                                  @Qualifier("privacyDeadlineLease") JobLease jobLease,
                                  PlatformTransactionManager transactions, Clock timeSource) {
        this.requests = repository;
        this.lifecycle = lifecycleService;
        this.notifier = notice;
        this.tasks = taskService;
        this.events = publisher;
        this.audit = auditService;
        this.lease = jobLease;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = timeSource;
    }

    /** Scheduled entry point: takes the lease, scans, releases it. */
    @Scheduled(initialDelayString = "${users.privacy.deadline-scan.initial-delay:PT2M}",
            fixedDelayString = "${users.privacy.deadline-scan.delay:PT10M}")
    public void run() {
        String owner = UUID.randomUUID().toString();
        if (!lease.acquire(owner)) {
            return;
        }
        try {
            scan();
        } finally {
            lease.release(owner);
        }
    }

    /**
     * @return how many reminders and overdue flags this pass produced
     */
    public Result scan() {
        Instant now = clock.instant();
        int warned = 0;
        for (DataRequest request : requests.dueForWarning(now)) {
            transaction.executeWithoutResult(status -> warn(request, now));
            warned++;
        }
        int expired = 0;
        for (DataRequest request : requests.dueForExpiry(now)) {
            transaction.executeWithoutResult(status -> expire(request, now));
            expired++;
        }
        return new Result(warned, expired);
    }

    private void warn(DataRequest request, Instant now) {
        List<UUID> resolvers = lifecycle.resolversOf(request);
        Map<String, Object> payload = new HashMap<>();
        payload.put("request_id", request.id().toString());
        payload.put("request_number", request.number());
        payload.put("institution_id", request.scopeKey());
        payload.put("due_at", request.dueAt().toString());
        payload.put("recipient_user_ids", resolvers.stream().map(UUID::toString).toList());
        events.publish(PrivacyEventTypes.REQUEST_DEADLINE_WARNING, request.id(),
                request.organizationId(), payload);
        requests.markWarned(request.id(), now);
        audit.action(DataRequestService.chainScope(request), "DEADLINE_WARNING", null, request.userId(),
                request.number(), "recipients=" + resolvers.size(), null);
    }

    private void expire(DataRequest request, Instant now) {
        requests.markOverdue(request.id(), now);
        DataRequest flagged = requests.find(request.id()).orElse(request);
        String chain = DataRequestService.chainScope(flagged);
        audit.action(chain, "REQUEST_OVERDUE", null, flagged.userId(), flagged.number(),
                "tier=" + flagged.tier(), null);
        audit.timeline(chain, flagged.id(), "OVERDUE", flagged.status().name(), null, null,
                DataRequestService.systemRole());
        notifier.notifyPerson(flagged, PrivacyEventTypes.REQUEST_EXPIRED,
                Map.of("remedies", List.of("AAIP", "HABEAS_DATA", "LEY_19549")));
        List<UUID> resolvers = lifecycle.resolversOf(flagged);
        tasks.issue(chain, DataRequestService.TASK_REVIEW, flagged.id(), flagged.number(),
                flagged.tier(), resolvers, flagged.dueAt(), true);
        if (flagged.tier() == ResolutionTier.ORGANIZATION) {
            audit.action(PrivacyScope.PLATFORM, "ORG_REQUEST_OVERDUE", null, null, flagged.scopeKey(),
                    "overdue=1", null);
        }
    }
}

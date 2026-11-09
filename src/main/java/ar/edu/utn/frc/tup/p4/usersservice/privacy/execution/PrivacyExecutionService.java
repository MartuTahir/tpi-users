package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local.LocalPrivacyExecutor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyNotifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestAction;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Orchestrates the execution of an approved erasure: it takes the snapshot of
 * the services expected to answer (users always included), applies the local
 * erasure as one more answer, and closes when every integrated service
 * answered. Services not yet integrated are reported to the person as
 * "pending integration" and are not awaited. A retention hold that is still
 * being placed postpones the erasure; an active hold blocks it and keeps the
 * request open.
 *
 * <p>The three steps (open, erase, close) are separate transactions: the local
 * erasure touches storage and Redis, which no transaction can roll back, and
 * every step is idempotent so a crash is finished by {@link #resume}.</p>
 */
// Javadoc keeps one line per @param; the orchestrator is the one place that closes executions.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.CouplingBetweenObjects",
        "PMD.TooManyFields", "PMD.AvoidDuplicateLiterals", "PMD.AvoidFieldNameMatchingMethodName",
        "PMD.AvoidLiteralsInIfCondition", "PMD.PreserveStackTrace"})
@Service
public class PrivacyExecutionService {

    /** Execution waiting for answers. */
    public static final String OPEN = "OPEN";

    /** Execution closed with every answer in. */
    public static final String COMPLETED = "COMPLETED";

    /** A service reported a hold: the execution stays open. */
    public static final String BLOCKED_BY_HOLD = "BLOCKED_BY_HOLD";

    /** An answer needs an admin (partial, error). */
    public static final String ATTENTION = "ATTENTION";

    /** Phase of the execution answer. */
    public static final String EXECUTION_PHASE = "EXECUTION";

    /** Times an order is sent again before the silent services are marked TIMED_OUT. */
    public static final int MAX_RESENDS = 3;

    /** The answers that count as done. */
    private static final List<String> DONE = List.of("EXECUTED", "NOT_APPLICABLE");

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Request persistence. */
    private final DataRequestRepository requests;

    /** Lifecycle. */
    private final DataRequestService lifecycle;

    /** Local erasure. */
    private final LocalPrivacyExecutor local;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Notices to the person. */
    private final PrivacyNotifier notifier;

    /** Tasks. */
    private final PrivacyTaskService tasks;

    /** Audit. */
    private final PrivacyAuditService audit;

    /** Terms. */
    private final RetentionTemplateService templates;

    /** Last organization admin rule. */
    private final AdministratorGuard administrators;

    /** One transaction per step. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate    JDBC access
     * @param repository      request persistence
     * @param lifecycleService lifecycle
     * @param localExecutor   local erasure
     * @param publisher       events
     * @param notice          notices to the person
     * @param taskService     tasks
     * @param auditService    audit
     * @param templateService terms
     * @param adminGuard      last organization admin rule
     * @param transactions    transaction manager
     * @param timeSource      clock
     */
    public PrivacyExecutionService(JdbcTemplate jdbcTemplate, DataRequestRepository repository,
                                   DataRequestService lifecycleService, LocalPrivacyExecutor localExecutor,
                                   PrivacyEventPublisher publisher, PrivacyNotifier notice,
                                   PrivacyTaskService taskService, PrivacyAuditService auditService,
                                   RetentionTemplateService templateService, AdministratorGuard adminGuard,
                                   PlatformTransactionManager transactions, Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.requests = repository;
        this.lifecycle = lifecycleService;
        this.local = localExecutor;
        this.events = publisher;
        this.notifier = notice;
        this.tasks = taskService;
        this.audit = auditService;
        this.templates = templateService;
        this.administrators = adminGuard;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = timeSource;
    }

    /**
     * Executes an approved erasure.
     *
     * @param request the request (APPROVED, ERASURE)
     * @param actorId the resolver executing it
     * @return the request after the execution (INFORMED when every service answered)
     */
    public DataRequest execute(DataRequest request, UUID actorId) {
        if (request.type() != DataRequestType.ERASURE) {
            throw invalid("TYPE_NOT_EXECUTABLE_YET");
        }
        if (request.status() != DataRequestStatus.APPROVED) {
            throw invalid(request.status().name());
        }
        UUID executionId = transaction.execute(status -> {
            requireNoPlacingHold(request);
            requireSuccessorFor(request);
            return open(request, actorId);
        });
        return run(executionId, request.id(), actorId);
    }

    /**
     * Finishes an execution that stopped half-way (crash, restart): the local
     * steps are idempotent.
     *
     * @param executionId the execution
     * @param actorId     who resumes it, or null for the system
     * @return the request
     */
    public DataRequest resume(UUID executionId, UUID actorId) {
        UUID requestId = UUID.fromString(jdbc.queryForObject("SELECT data_request_id FROM "
                + "privacy_executions WHERE id = ?", String.class, executionId.toString()));
        return run(executionId, requestId, actorId);
    }

    /**
     * @param userId a person
     * @return the executions of that person stopped by a retention hold
     */
    public List<UUID> blockedExecutionsOf(UUID userId) {
        return jdbc.queryForList("SELECT id FROM privacy_executions WHERE user_id = ? AND status = ?",
                String.class, userId.toString(), BLOCKED_BY_HOLD).stream().map(UUID::fromString).toList();
    }

    /**
     * Re-issues an execution that a hold stopped, with a new execution id,
     * once the hold is released. The old execution is closed as SUPERSEDED.
     *
     * @param blockedId the BLOCKED_BY_HOLD execution
     * @param actorId   who released the hold
     * @return the request after the new execution
     */
    public DataRequest reopen(UUID blockedId, UUID actorId) {
        UUID[] ids = new UUID[2];
        transaction.executeWithoutResult(tx -> {
            Map<String, Object> old = execution(blockedId);
            if (!BLOCKED_BY_HOLD.equals(old.get("status"))) {
                throw invalid((String) old.get("status"));
            }
            UUID id = UUID.randomUUID();
            ids[0] = id;
            ids[1] = UUID.fromString((String) old.get("data_request_id"));
            jdbc.update("INSERT INTO privacy_executions (id, data_request_id, user_id, scope_key, type, status, "
                    + "supersedes_id, expected_services, pending_integration, applied_terms, opened_by, "
                    + "opened_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id.toString(),
                    old.get("data_request_id"), old.get("user_id"), old.get("scope_key"), old.get("type"),
                    OPEN, blockedId.toString(), old.get("expected_services"), old.get("pending_integration"),
                    old.get("applied_terms"), actorId.toString(), now());
            setStatus(blockedId, "SUPERSEDED", true);
            DataRequest request = requests.find(ids[1]).orElseThrow();
            audit.action(DataRequestService.chainScope(request), "EXECUTION_REISSUED", actorId,
                    request.userId(), request.number(), "supersedes=" + blockedId, null);
            if (((String) old.get("expected_services")).contains(",")) {
                publishRequested(request, id);
            }
        });
        return run(ids[0], ids[1], actorId);
    }

    /**
     * Records the answer of a service and closes the execution when complete.
     * Idempotent per (execution, user, service, phase).
     *
     * @param executionId the execution
     * @param service     who answers
     * @param phase       EXECUTION or EXPIRY
     * @param status      EXECUTED, PARTIAL, BLOCKED_BY_HOLD, NOT_APPLICABLE, ERROR or DRY_RUN
     * @param counts      counts only, or null
     * @param eventId     the event that carried it, for deduplication, or null
     * @param actorId     who triggered the close, or null
     * @return whether the answer was new
     */
    public boolean recordResponse(UUID executionId, String service, String phase, String status,
                                  String counts, UUID eventId, UUID actorId) {
        Boolean fresh = transaction.execute(tx -> {
            Map<String, Object> execution = execution(executionId);
            int inserted = jdbc.update("INSERT IGNORE INTO privacy_execution_responses (execution_id, "
                    + "user_id, service, phase, status, counts, event_id, received_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", executionId.toString(), execution.get("user_id"),
                    service, phase, status, counts, eventId == null ? null : eventId.toString(),
                    now());
            return inserted == 1;
        });
        if (Boolean.TRUE.equals(fresh)) {
            close(executionId, actorId);
        }
        return Boolean.TRUE.equals(fresh);
    }



    /** @return the name of this service in the expected-services list */
    public String localService() {
        return LocalPrivacyExecutor.SERVICE;
    }

    /**
     * @param executionId an execution
     * @return the services it waits for, or empty when it does not exist
     */
    public Optional<List<String>> expectedServices(UUID executionId) {
        List<String> rows = jdbc.queryForList("SELECT expected_services FROM privacy_executions "
                + "WHERE id = ?", String.class, executionId.toString());
        return rows.isEmpty() ? Optional.empty() : Optional.of(List.of(rows.get(0).split(",")));
    }

    /**
     * Executions that are still waiting for a service: sends the same order
     * again (same execution id) up to {@link #MAX_RESENDS} times, one every
     * {@code interval}, and then records TIMED_OUT for the silent services,
     * which sends the execution to ATTENTION.
     *
     * @param interval time between sends
     * @return how many executions were resent or timed out
     */
    public int sweepTimeouts(Duration interval) {
        List<Map<String, Object>> open = jdbc.queryForList("SELECT id, data_request_id, expected_services, "
                + "resend_count, COALESCE(last_sent_at, opened_at) AS last_sent FROM privacy_executions "
                + "WHERE status = ? AND type = 'ERASURE'", OPEN);
        int touched = 0;
        for (Map<String, Object> row : open) {
            UUID executionId = UUID.fromString((String) row.get("id"));
            List<String> silent = silentServices(executionId, (String) row.get("expected_services"));
            if (silent.isEmpty() || ((LocalDateTime) row.get("last_sent")).isAfter(now().minus(
                    intervalFor(silent, interval)))) {
                continue;
            }
            touched++;
            if (((Number) row.get("resend_count")).intValue() < MAX_RESENDS) {
                transaction.executeWithoutResult(tx -> {
                    requests.find(UUID.fromString((String) row.get("data_request_id")))
                            .ifPresent(request -> publishRequested(request, executionId));
                    jdbc.update("UPDATE privacy_executions SET resend_count = resend_count + 1, "
                            + "last_sent_at = ? WHERE id = ?", now(), executionId.toString());
                });
            } else {
                for (String service : silent) {
                    recordResponse(executionId, service, EXECUTION_PHASE, "TIMED_OUT", null, null, null);
                }
            }
        }
        return touched;
    }

    /**
     * The shortest of the global interval and the response timeout of the silent services.
     *
     * @param silent services that did not answer
     * @param global the global interval
     * @return the interval to wait before sending the order again
     */
    private Duration intervalFor(List<String> silent, Duration global) {
        Duration shortest = global;
        for (String service : silent) {
            List<Integer> hours = jdbc.queryForList("SELECT response_timeout_hours FROM privacy_expected_services "
                    + "WHERE service = ?", Integer.class, service);
            if (!hours.isEmpty() && Duration.ofHours(hours.get(0)).compareTo(shortest) < 0) {
                shortest = Duration.ofHours(hours.get(0));
            }
        }
        return shortest;
    }

    /**
     * Sends the order again right now, on the administrator's request. A stopped execution (ATTENTION with
     * timed-out services) is reopened so those services can answer.
     *
     * @param executionId an ERASURE execution waiting for services
     * @return whether it was resent
     */
    public boolean resend(UUID executionId) {
        Map<String, Object> row = execution(executionId);
        String status = (String) row.get("status");
        if (!"ERASURE".equals(row.get("type")) || (!OPEN.equals(status) && !ATTENTION.equals(status))) {
            return false;
        }
        transaction.executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM privacy_execution_responses WHERE execution_id = ? AND status = 'TIMED_OUT'",
                    executionId.toString());
            jdbc.update("UPDATE privacy_executions SET status = ?, resend_count = 0, last_sent_at = ? WHERE id = ?",
                    OPEN, now(), executionId.toString());
            requests.find(UUID.fromString((String) row.get("data_request_id")))
                    .ifPresent(request -> publishRequested(request, executionId));
        });
        return true;
    }

    /**
     * Looks at an execution again, after an administrator justified an answer.
     *
     * @param executionId the execution
     * @param actorId     who justified it
     */
    public void reevaluate(UUID executionId, UUID actorId) {
        close(executionId, actorId);
    }

    private List<String> silentServices(UUID executionId, String expected) {
        List<String> answered = jdbc.queryForList("SELECT service FROM privacy_execution_responses "
                + "WHERE execution_id = ? AND phase = ?", String.class, executionId.toString(),
                EXECUTION_PHASE);
        return List.of(expected.split(",")).stream().filter(service -> !answered.contains(service)).toList();
    }
    private UUID open(DataRequest request, UUID actorId) {
        List<Map<String, Object>> services = jdbc.queryForList("SELECT service, integrated FROM "
                + "privacy_expected_services WHERE enabled = TRUE ORDER BY service");
        List<String> expected = new ArrayList<>();
        List<String> pending = new ArrayList<>();
        for (Map<String, Object> row : services) {
            String service = (String) row.get("service");
            if (Boolean.TRUE.equals(row.get("integrated"))) {
                expected.add(service);
            } else {
                pending.add(service);
            }
        }
        if (!expected.contains(LocalPrivacyExecutor.SERVICE)) {
            expected.add(0, LocalPrivacyExecutor.SERVICE);
        }
        UUID id = UUID.randomUUID();
        String terms = templates.current(request.scopeKey()).terms().stream()
                .map(term -> term.dataKey() + "=" + term.termDays()).collect(Collectors.joining(","));
        jdbc.update("INSERT INTO privacy_executions (id, data_request_id, user_id, scope_key, type, status, "
                + "expected_services, pending_integration, applied_terms, opened_by, opened_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id.toString(), request.id().toString(),
                request.userId().toString(), request.scopeKey(), request.type().name(), OPEN,
                String.join(",", expected), pending.isEmpty() ? null : String.join(",", pending), terms,
                actorId.toString(), now());
        lifecycle.advance(request, DataRequestAction.EXECUTE, actorId, "EXECUTION_STARTED");
        audit.action(DataRequestService.chainScope(request), "EXECUTION_STARTED", actorId, request.userId(),
                request.number(), "services=" + expected.size() + ";pending=" + pending.size(), null);
        if (expected.size() > 1) {
            publishRequested(request, id);
        }
        return id;
    }

    /**
     * Publishes (or re-publishes, with the same execution id) the erasure
     * order the other services act on.
     *
     * @param request     the request
     * @param executionId the execution
     */
    public void publishRequested(DataRequest request, UUID executionId) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("execution_id", executionId.toString());
        payload.put("user_id", request.userId().toString());
        payload.put("request_id", request.id().toString());
        payload.put("institution_id", request.scopeKey());
        payload.put("scope_data_keys", request.scopeDataKeys());
        events.publish("USER_ERASURE_REQUESTED", request.userId(), request.organizationId(), payload);
    }

    private DataRequest run(UUID executionId, UUID requestId, UUID actorId) {
        String status = (String) execution(executionId).get("status");
        if (OPEN.equals(status) || ATTENTION.equals(status)) {
            UUID userId = UUID.fromString((String) execution(executionId).get("user_id"));
            if (activeHold(userId)) {
                recordResponse(executionId, LocalPrivacyExecutor.SERVICE, EXECUTION_PHASE,
                        "BLOCKED_BY_HOLD", null, null, actorId);
            } else {
                Map<String, Integer> counts = local.eraseAandB(userId);
                recordResponse(executionId, LocalPrivacyExecutor.SERVICE, EXECUTION_PHASE, "EXECUTED",
                        counts.toString(), null, actorId);
            }
        }
        return requests.find(requestId).orElseThrow();
    }

    private void close(UUID executionId, UUID actorId) {
        Map<String, Object> execution = execution(executionId);
        if (!OPEN.equals(execution.get("status")) && !ATTENTION.equals(execution.get("status"))) {
            return;
        }
        List<String> expected = List.of(((String) execution.get("expected_services")).split(","));
        Map<String, String> answers = new HashMap<>();
        jdbc.query("SELECT service, status FROM privacy_execution_responses WHERE execution_id = ? "
                + "AND phase = ?", rs -> {
            answers.put(rs.getString(1), rs.getString(2));
        }, executionId.toString(), EXECUTION_PHASE);
        if (!answers.keySet().containsAll(expected)) {
            return;
        }
        DataRequest request = requests.find(UUID.fromString((String) execution.get("data_request_id")))
                .orElseThrow();
        if (answers.containsValue("BLOCKED_BY_HOLD")) {
            transaction.executeWithoutResult(tx -> {
                setStatus(executionId, BLOCKED_BY_HOLD, false);
                audit.action(DataRequestService.chainScope(request), "EXECUTION_BLOCKED_BY_HOLD", actorId,
                        request.userId(), request.number(), null, null);
            });
            return;
        }
        List<String> justified = jdbc.queryForList("SELECT service FROM execution_response_justifications "
                + "WHERE execution_id = ? AND phase = ?", String.class, executionId.toString(), EXECUTION_PHASE);
        if (!answers.entrySet().stream().allMatch(e -> DONE.contains(e.getValue())
                || justified.contains(e.getKey()))) {
            transaction.executeWithoutResult(tx -> {
                setStatus(executionId, ATTENTION, false);
                tasks.issue(DataRequestService.chainScope(request), "EXECUTION_ATTENTION", request.id(),
                        request.number(), request.tier(), lifecycle.resolversOf(request), request.dueAt(),
                        true);
            });
            return;
        }
        complete(executionId, request, actorId);
    }

    private void complete(UUID executionId, DataRequest request, UUID actorId) {
        transaction.executeWithoutResult(tx -> {
            DataRequest confirmed = lifecycle.advance(request, DataRequestAction.CONFIRM_ALL, actorId,
                    "CONFIRMED_BY_ALL");
            Map<String, Object> extra = new HashMap<>();
            extra.put("pending_integration", pendingOf(executionId));
            notifier.notifyPerson(confirmed, PrivacyEventTypes.REQUEST_COMPLETED, extra);
        });
        local.sealAndPseudonymize(request.userId(), request.id(), executionId, actorId);
        transaction.executeWithoutResult(tx -> {
            DataRequest confirmed = requests.find(request.id()).orElseThrow();
            lifecycle.informUnlessOfficial(confirmed, actorId, "INFORMED");
            setStatus(executionId, COMPLETED, true);
            tasks.closeFor(request.id(), actorId, DataRequestService.chainScope(request));
            audit.action(DataRequestService.chainScope(request), "EXECUTION_COMPLETED", actorId,
                    request.userId(), request.number(), "execution=" + executionId, null);
        });
    }

    private void setStatus(UUID executionId, String status, boolean closed) {
        jdbc.update("UPDATE privacy_executions SET status = ?, closed_at = IF(?, ?, closed_at) WHERE id = ?",
                status, closed, now(), executionId.toString());
    }

    private String pendingOf(UUID executionId) {
        List<String> pending = jdbc.queryForList("SELECT pending_integration FROM privacy_executions "
                + "WHERE id = ?", String.class, executionId.toString());
        return pending.isEmpty() || pending.get(0) == null ? "" : pending.get(0);
    }

    private Map<String, Object> execution(UUID id) {
        return jdbc.queryForMap("SELECT * FROM privacy_executions WHERE id = ?", id.toString());
    }

    private boolean activeHold(UUID userId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM retention_holds WHERE user_id = ? "
                + "AND status = 'ACTIVE'", Integer.class, userId.toString());
        return count != null && count > 0;
    }

    private void requireNoPlacingHold(DataRequest request) {
        Integer placing = jdbc.queryForObject("SELECT COUNT(*) FROM retention_holds WHERE user_id = ? "
                + "AND status = 'PLACING'", Integer.class, request.userId().toString());
        if (placing != null && placing > 0) {
            throw invalid("HOLD_PLACING");
        }
    }

    private void requireSuccessorFor(DataRequest request) {
        UUID organization = request.organizationId();
        if (organization != null) {
            try {
                administrators.requireRemainsWithout(organization, request.userId());
            } catch (PermissionRuleException e) {
                throw ApiException.lastOrgAdmin();
            }
        } else {
            Integer others = jdbc.queryForObject("SELECT COUNT(*) FROM user_pack_assignments a JOIN "
                    + "permission_packs p ON p.id = a.pack_id JOIN users u ON u.id = a.user_id WHERE "
                    + "p.pack_key = 'PLATFORM_SUPER_ADMIN' AND p.organization_id IS NULL AND p.deleted_at "
                    + "IS NULL AND u.deleted_at IS NULL AND u.id <> ?", Integer.class,
                    request.userId().toString());
            Integer holds = jdbc.queryForObject("SELECT COUNT(*) FROM user_pack_assignments a JOIN "
                    + "permission_packs p ON p.id = a.pack_id WHERE p.pack_key = 'PLATFORM_SUPER_ADMIN' "
                    + "AND a.user_id = ?", Integer.class, request.userId().toString());
            if (holds != null && holds > 0 && (others == null || others == 0)) {
                throw ApiException.lastAdmin();
            }
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static ApiException invalid(String status) {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                "The execution does not apply in this state.", Map.of("status", status));
    }
}

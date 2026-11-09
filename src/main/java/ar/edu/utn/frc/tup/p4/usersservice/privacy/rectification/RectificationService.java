package ar.edu.utn.frc.tup.p4.usersservice.privacy.rectification;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyCrypto;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RectificationItemBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyNotifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestAction;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Rectification and update (art. 16.1 and 16.6 of Ley 25.326). The values the
 * person gives are stored encrypted with the request and never travel in an
 * event; while the request is open the data is marked "under review". Users
 * applies the fields it owns, and every other service fetches its items by
 * request id from the internal endpoint and answers with a status per item.
 * The request ends when every expected service answered.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects",
        "PMD.AvoidInstantiatingObjectsInLoops",
        "PMD.GodClass", "PMD.ExcessiveImports", "PMD.AvoidLiteralsInIfCondition", "PMD.TooManyFields"})
@Service
public class RectificationService {

    /** Name of this service among the expected ones. */
    private static final String SELF = "users";

    /** Fields this service lets a rectification change, per data key. */
    private static final Map<String, Set<String>> OWN_FIELDS = Map.of(
            "users.identity", Set.of("first_names", "last_names"));

    /** Item status: waiting for the owner of the data. */
    private static final String PENDING = "PENDING";

    /** Item status: applied. */
    private static final String APPLIED = "APPLIED";

    /** Longest name a rectification may set. */
    private static final int NAME_MAX = 100;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Encryption. */
    private final PrivacyCrypto crypto;

    /** Request lifecycle. */
    private final DataRequestService lifecycle;

    /** Requests. */
    private final DataRequestRepository requests;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Notices to the person. */
    private final PrivacyNotifier notifier;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Tasks. */
    private final PrivacyTaskService tasks;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Accounts. */
    private final UserRepository users;

    /** Directory event of an account. */
    private final UserUpsertedPublisher upserted;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate     JDBC access
     * @param sealer           encryption
     * @param lifecycleService request lifecycle
     * @param repository       requests
     * @param publisher        events
     * @param notifierBean     notices to the person
     * @param auditService     audit chains
     * @param taskService      tasks
     * @param transactions     transaction manager
     * @param systemClock      clock
     * @param userRepository   accounts
     * @param upsertedPublisher publishes the directory copy of an account
     */
    public RectificationService(JdbcTemplate jdbcTemplate, PrivacyCrypto sealer,
                                DataRequestService lifecycleService, DataRequestRepository repository,
                                PrivacyEventPublisher publisher, PrivacyNotifier notifierBean,
                                PrivacyAuditService auditService, PrivacyTaskService taskService,
                                PlatformTransactionManager transactions, Clock systemClock,
                                UserRepository userRepository, UserUpsertedPublisher upsertedPublisher) {
        this.users = userRepository;
        this.upserted = upsertedPublisher;
        this.jdbc = jdbcTemplate;
        this.crypto = sealer;
        this.lifecycle = lifecycleService;
        this.requests = repository;
        this.events = publisher;
        this.notifier = notifierBean;
        this.audit = auditService;
        this.tasks = taskService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Stores the items of a rectification or update and marks the data as
     * under review.
     *
     * @param request the request just filed
     * @param items   what the person wants corrected
     */
    public void record(DataRequest request, List<RectificationItemBody> items) {
        if (items == null || items.isEmpty()) {
            throw ApiException.validation("A rectification needs at least one item");
        }
        transaction.executeWithoutResult(tx -> {
            LocalDateTime now = now();
            for (RectificationItemBody item : items) {
                PrivacyCrypto.Sealed sealed = crypto.seal(item.newValue());
                jdbc.update("INSERT INTO data_request_items (id, data_request_id, data_key, field_name, "
                        + "new_value_enc, nonce, key_version, evidence_ref, status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID().toString(),
                        request.id().toString(), item.dataKey(), item.fieldName(), sealed.ciphertext(),
                        sealed.nonce(), PrivacyCrypto.KEY_VERSION, item.evidenceRef(), PENDING, now);
            }
            jdbc.update("UPDATE users SET data_under_review_at = COALESCE(data_under_review_at, ?) WHERE id = ?",
                    now, request.userId().toString());
            audit.action(DataRequestService.chainScope(request), "RECTIFICATION_ITEMS_RECORDED", null,
                    request.userId(), request.number(), "items=" + items.size(), null);
        });
    }

    /**
     * Executes an approved rectification: applies the fields of this service
     * and tells the others to fetch theirs.
     *
     * @param request the request (APPROVED, RECTIFICATION or UPDATE)
     * @param actorId the resolver executing it
     * @return the request after the execution started (INFORMED when only users was involved)
     */
    public DataRequest execute(DataRequest request, UUID actorId) {
        if (request.status() != DataRequestStatus.APPROVED || (request.type() != DataRequestType.RECTIFICATION
                && request.type() != DataRequestType.UPDATE)) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                    "The rectification does not apply in this state.", Map.of("status", request.status().name()));
        }
        UUID executionId = UUID.randomUUID();
        transaction.executeWithoutResult(tx -> {
            List<String> expected = owners(request);
            jdbc.update("INSERT INTO privacy_executions (id, data_request_id, user_id, scope_key, type, status, "
                    + "expected_services, opened_by, opened_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    executionId.toString(), request.id().toString(), request.userId().toString(),
                    request.scopeKey(), request.type().name(), "OPEN", String.join(",", expected),
                    actorId.toString(), now());
            lifecycle.advance(request, DataRequestAction.EXECUTE, actorId, "EXECUTION_STARTED");
            audit.action(DataRequestService.chainScope(request), "RECTIFICATION_STARTED", actorId,
                    request.userId(), request.number(), "services=" + expected.size(), null);
            if (expected.size() > 1 || !expected.contains(SELF)) {
                Map<String, Object> payload = new HashMap<>();
                payload.put("execution_id", executionId.toString());
                payload.put("request_id", request.id().toString());
                payload.put("user_id", request.userId().toString());
                payload.put("institution_id", request.scopeKey());
                events.publish("DATA_RECTIFICATION_REQUESTED", request.userId(), request.organizationId(),
                        payload);
            }
        });
        if (owners(request).contains(SELF)) {
            applyOwn(request, executionId);
            recordResponse(executionId, SELF, "EXECUTED");
        }
        return requests.find(request.id()).orElseThrow();
    }

    /**
     * Records the answer of a service for its items and finishes the request
     * when every expected service answered.
     *
     * @param executionId the rectification execution
     * @param service     who answers
     * @param status      EXECUTED, NOT_APPLICABLE, PARTIAL or ERROR
     * @return whether the answer was new
     */
    public boolean recordResponse(UUID executionId, String service, String status) {
        Boolean fresh = transaction.execute(tx -> jdbc.update("INSERT IGNORE INTO privacy_execution_responses "
                + "(execution_id, user_id, service, phase, status, received_at) SELECT id, user_id, ?, "
                + "'EXECUTION', ?, ? FROM privacy_executions WHERE id = ?", service, status, now(),
                executionId.toString()) == 1);
        if (Boolean.TRUE.equals(fresh)) {
            finishIfComplete(executionId);
        }
        return Boolean.TRUE.equals(fresh);
    }

    /**
     * The items a service must apply, with their decrypted values, only while
     * an open rectification waits for it.
     *
     * @param requestId the request
     * @param service   the calling service
     * @return the items of that service (data keys starting with {@code service.})
     */
    public Optional<List<Map<String, Object>>> itemsFor(UUID requestId, String service) {
        Integer open = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_executions WHERE data_request_id = ? "
                + "AND status = 'OPEN' AND FIND_IN_SET(?, expected_services) > 0", Integer.class,
                requestId.toString(), service);
        if (open == null || open == 0) {
            return Optional.empty();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT id, data_key, field_name, new_value_enc, nonce, "
                + "evidence_ref FROM data_request_items WHERE data_request_id = ? AND data_key LIKE ? "
                + "ORDER BY created_at, id", requestId.toString(), service + ".%")) {
            Map<String, Object> item = new HashMap<>();
            item.put("item_id", row.get("id"));
            item.put("data_key", row.get("data_key"));
            item.put("field_name", row.get("field_name"));
            item.put("new_value", crypto.open((byte[]) row.get("new_value_enc"), (byte[]) row.get("nonce")));
            item.put("evidence_ref", row.get("evidence_ref"));
            items.add(item);
        }
        return Optional.of(items);
    }

    /**
     * @param executionId an execution
     * @return the services it waits for, or empty when it is not an open rectification
     */
    public Optional<List<String>> expectedServices(UUID executionId) {
        List<String> rows = jdbc.queryForList("SELECT expected_services FROM privacy_executions WHERE id = ? "
                + "AND type IN ('RECTIFICATION', 'UPDATE') AND status = 'OPEN'", String.class,
                executionId.toString());
        return rows.isEmpty() ? Optional.empty() : Optional.of(List.of(rows.get(0).split(",")));
    }

    private List<String> owners(DataRequest request) {
        List<String> services = new ArrayList<>();
        for (String key : jdbc.queryForList("SELECT DISTINCT data_key FROM data_request_items WHERE "
                + "data_request_id = ?", String.class, request.id().toString())) {
            String service = key.contains(".") ? key.substring(0, key.indexOf('.')) : key;
            if (!services.contains(service)) {
                services.add(service);
            }
        }
        return services;
    }

    private void applyOwn(DataRequest request, UUID executionId) {
        transaction.executeWithoutResult(tx -> {
            boolean changed = false;
            for (Map<String, Object> row : jdbc.queryForList("SELECT id, data_key, field_name, new_value_enc, "
                    + "nonce FROM data_request_items WHERE data_request_id = ? AND data_key LIKE 'users.%'",
                    request.id().toString())) {
                Set<String> allowed = OWN_FIELDS.getOrDefault((String) row.get("data_key"), Set.of());
                String field = (String) row.get("field_name");
                String status = "NOT_APPLICABLE";
                if (allowed.contains(field)) {
                    String value = crypto.open((byte[]) row.get("new_value_enc"), (byte[]) row.get("nonce"));
                    if (value.isBlank() || value.length() > NAME_MAX) {
                        status = "REJECTED";
                    } else {
                        jdbc.update("UPDATE users SET " + field + " = ? WHERE id = ?", value.trim(),
                                request.userId().toString());
                        status = APPLIED;
                        changed = true;
                    }
                }
                jdbc.update("UPDATE data_request_items SET status = ? WHERE id = ?", status, row.get("id"));
            }
            if (changed) {
                users.findById(request.userId()).ifPresent(upserted::publish);
            }
            audit.action(DataRequestService.chainScope(request), "RECTIFICATION_APPLIED", null, request.userId(),
                    request.number(), "execution=" + executionId, null);
        });
    }

    private void finishIfComplete(UUID executionId) {
        Map<String, Object> execution = jdbc.queryForMap("SELECT * FROM privacy_executions WHERE id = ?",
                executionId.toString());
        if (!"OPEN".equals(execution.get("status"))) {
            return;
        }
        List<String> expected = List.of(((String) execution.get("expected_services")).split(","));
        Map<String, String> answers = new HashMap<>();
        jdbc.query("SELECT service, status FROM privacy_execution_responses WHERE execution_id = ? "
                + "AND phase = 'EXECUTION'", rs -> {
            answers.put(rs.getString(1), rs.getString(2));
        }, executionId.toString());
        if (!answers.keySet().containsAll(expected)) {
            return;
        }
        DataRequest request = requests.find(UUID.fromString((String) execution.get("data_request_id")))
                .orElseThrow();
        if (!answers.values().stream().allMatch(s -> "EXECUTED".equals(s) || "NOT_APPLICABLE".equals(s))) {
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE privacy_executions SET status = 'ATTENTION' WHERE id = ?",
                        executionId.toString());
                tasks.issue(DataRequestService.chainScope(request), "EXECUTION_ATTENTION", request.id(),
                        request.number(), request.tier(), lifecycle.resolversOf(request), request.dueAt(), true);
            });
            return;
        }
        transaction.executeWithoutResult(tx -> {
            jdbc.update("UPDATE privacy_executions SET status = 'COMPLETED', closed_at = ? WHERE id = ?", now(),
                    executionId.toString());
            DataRequest confirmed = lifecycle.advance(request, DataRequestAction.CONFIRM_ALL, null,
                    "CONFIRMED_BY_ALL");
            notifier.notifyPerson(confirmed, PrivacyEventTypes.REQUEST_COMPLETED, new HashMap<>());
            lifecycle.advance(confirmed, DataRequestAction.INFORM, null, "INFORMED");
            Map<String, Object> payload = new HashMap<>();
            payload.put("execution_id", executionId.toString());
            payload.put("request_id", request.id().toString());
            payload.put("user_id", request.userId().toString());
            events.publish("DATA_RECTIFICATION_COMPLETED", request.userId(), request.organizationId(), payload);
            tasks.closeFor(request.id(), null, DataRequestService.chainScope(request));
        });
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.privacy.operations;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ExecutionResponseView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ExecutionView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.HoldSummary;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.InventoryEntry;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.InventoryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.PreviewLine;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.PreviewResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.Proposal;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local.ErasurePlan;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestAction;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What an administrator needs to decide and to follow a request: the inventory of what it reaches with a
 * proposed decision, a dry run of the execution, the answers of each service, and the steps an administrator
 * carries out by hand (justify an answer, resend the order, tell the external recipients, register the
 * delivery through the official channel, mark the request as informed). Every read is logged and every action
 * needs the same checks as resolving the request.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects", "PMD.GodClass",
        "PMD.ExcessiveImports", "PMD.TooManyMethods", "PMD.AvoidInstantiatingObjectsInLoops"})
@Service
public class RequestOperationsService {

    /** Follow-up kind: the external recipients were told. */
    public static final String EXTERNAL_NOTIFIED = "EXTERNAL_RECIPIENTS_NOTIFIED";

    /** Follow-up kind: the answer was delivered through the institutional channel. */
    public static final String OFFICIAL_DELIVERY = "OFFICIAL_DELIVERY";

    /** Parts of a response id: execution, service and phase. */
    private static final int RESPONSE_ID_PARTS = 3;

    /** Name of this service in the expected-services list. */
    private static final String SELF = "users";

    /** Legal basis cited when a hold stops part of an erasure. */
    private static final String HOLD_NORM = "Ley 25.326 art. 16.5 y 17";

    /** Statuses a request can be rejected in the proposal when it has nothing to act on. */
    private static final Set<DataRequestType> NEEDS_ITEMS = Set.of(DataRequestType.RECTIFICATION,
            DataRequestType.UPDATE);

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Checks of the administrator on a request. */
    private final PrivacyAdminService admin;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Tasks. */
    private final PrivacyTaskService tasks;

    /** Orchestrator. */
    private final PrivacyExecutionService execution;

    /** Request lifecycle. */
    private final DataRequestService lifecycle;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate    JDBC access
     * @param adminService    checks of the administrator on a request
     * @param auditService    audit chains
     * @param taskService     tasks
     * @param executions      orchestrator
     * @param lifecycleService request lifecycle
     * @param transactions    transaction manager
     * @param systemClock     clock
     */
    public RequestOperationsService(JdbcTemplate jdbcTemplate, PrivacyAdminService adminService,
                                    PrivacyAuditService auditService, PrivacyTaskService taskService,
                                    PrivacyExecutionService executions, DataRequestService lifecycleService,
                                    PlatformTransactionManager transactions, Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.admin = adminService;
        this.audit = auditService;
        this.tasks = taskService;
        this.execution = executions;
        this.lifecycle = lifecycleService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * The catalog entries the request reaches, per service, with the holds that block it and the proposed
     * decision.
     *
     * @param actor the administrator
     * @param id    the request
     * @return the inventory
     */
    public InventoryResponse inventory(Actor actor, UUID id) {
        DataRequest request = admin.visible(actor, id);
        List<HoldSummary> holds = holds(request.userId());
        boolean erasure = request.type() == DataRequestType.ERASURE;
        Set<String> keys = scopeKeys(request);
        Set<String> integrated = new java.util.HashSet<>(jdbc.queryForList("SELECT service FROM "
                + "privacy_expected_services WHERE enabled = TRUE AND integrated = TRUE", String.class));
        integrated.add(SELF);
        List<InventoryEntry> entries = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT data_key, service, section, category, action, "
                + "term_days, recipients FROM privacy_data_catalog ORDER BY service, data_key")) {
            String key = (String) row.get("data_key");
            if (!keys.isEmpty() && !keys.contains(key)) {
                continue;
            }
            String service = (String) row.get("service");
            entries.add(new InventoryEntry(key, service, (String) row.get("section"),
                    String.valueOf(row.get("category")), (String) row.get("action"),
                    ((Number) row.get("term_days")).intValue(), (String) row.get("recipients"),
                    integrated.contains(service), erasure && !holds.isEmpty()));
        }
        transaction.executeWithoutResult(tx -> audit.access(chain(request), "REQUEST_INVENTORY_READ", actor.id(),
                request.userId(), request.number()));
        return new InventoryResponse(id.toString(), entries, holds, propose(request, holds));
    }

    /**
     * Dry run: how many rows each category would touch. Nothing is changed.
     *
     * @param actor the administrator
     * @param id    the request
     * @return counts per service and category
     */
    public PreviewResponse preview(Actor actor, UUID id) {
        DataRequest request = admin.visible(actor, id);
        List<PreviewLine> lines = new ArrayList<>();
        if (request.type() == DataRequestType.ERASURE) {
            String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class,
                    request.userId().toString());
            for (ErasurePlan.Step step : ErasurePlan.steps()) {
                String value = step.action().endsWith("EMAIL") ? email : request.userId().toString();
                Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + step.table() + " WHERE "
                        + step.key() + " = ?", Integer.class, value);
                lines.add(new PreviewLine(SELF, String.valueOf(step.category()), step.table(), rows, "COUNTED"));
            }
            lines.add(new PreviewLine(SELF, "C", "user_identity_sealed", 1, "COUNTED"));
            for (String service : jdbc.queryForList("SELECT service FROM privacy_expected_services WHERE "
                    + "enabled = TRUE AND service <> 'users' ORDER BY service", String.class)) {
                Integer integrated = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_expected_services WHERE "
                        + "service = ? AND integrated = TRUE", Integer.class, service);
                lines.add(new PreviewLine(service, null, null, null,
                        integrated != null && integrated > 0 ? "NO_PREVIEW" : "PENDING_INTEGRATION"));
            }
        }
        transaction.executeWithoutResult(tx -> audit.access(chain(request), "REQUEST_PREVIEW_READ", actor.id(),
                request.userId(), request.number()));
        return new PreviewResponse(id.toString(), lines);
    }

    /**
     * The executions of a request and what each service answered.
     *
     * @param actor the administrator
     * @param id    the request
     * @return the executions, newest first
     */
    public List<ExecutionView> executions(Actor actor, UUID id) {
        DataRequest request = admin.visible(actor, id);
        List<ExecutionView> views = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM privacy_executions WHERE "
                + "data_request_id = ? ORDER BY opened_at DESC", id.toString())) {
            String executionId = (String) row.get("id");
            List<ExecutionResponseView> responses = jdbc.query("SELECT r.service, r.phase, r.status, r.counts, "
                    + "r.received_at, (SELECT COUNT(*) FROM execution_response_justifications j WHERE "
                    + "j.execution_id = r.execution_id AND j.service = r.service AND j.phase = r.phase) AS justified "
                    + "FROM privacy_execution_responses r WHERE r.execution_id = ? ORDER BY r.received_at, r.service",
                    (rs, n) -> new ExecutionResponseView(executionId + ":" + rs.getString("service") + ":"
                            + rs.getString("phase"), rs.getString("service"), rs.getString("phase"),
                            rs.getString("status"), rs.getString("counts"),
                            rs.getObject("received_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                            rs.getInt("justified") > 0), executionId);
            views.add(new ExecutionView(executionId, (String) row.get("type"), (String) row.get("status"),
                    (String) row.get("supersedes_id"), split((String) row.get("expected_services")),
                    split((String) row.get("pending_integration")),
                    ((Number) row.get("resend_count")).intValue(), instant(row.get("last_sent_at")),
                    instant(row.get("opened_at")), responses));
        }
        transaction.executeWithoutResult(tx -> audit.access(chain(request), "REQUEST_EXECUTIONS_READ", actor.id(),
                request.userId(), request.number()));
        return views;
    }

    /**
     * Sends the order of an execution again, now.
     *
     * @param actor       the administrator
     * @param id          the request
     * @param executionId the execution
     * @param confirmed   password and second factor
     * @return the executions after the resend
     */
    public List<ExecutionView> resend(Actor actor, UUID id, UUID executionId, Confirmation confirmed) {
        DataRequest request = admin.resolve(actor, id, confirmed);
        requireExecutionOf(id, executionId);
        if (!execution.resend(executionId)) {
            throw invalid("EXECUTION_NOT_WAITING");
        }
        transaction.executeWithoutResult(tx -> audit.action(chain(request), "EXECUTION_RESENT", actor.id(),
                request.userId(), request.number(), "execution=" + executionId, null));
        return executions(actor, id);
    }

    /**
     * Accepts an answer that is not EXECUTED (partial, error, timed out, not applicable) with a code and a
     * note; the execution is looked at again and may close.
     *
     * @param actor      the administrator
     * @param id         the request
     * @param responseId executionId:service:phase
     * @param code       why it is accepted
     * @param note       free text, or null
     * @param confirmed  password and second factor
     * @return the executions after the justification
     */
    public List<ExecutionView> justify(Actor actor, UUID id, String responseId, String code, String note,
                                       Confirmation confirmed) {
        DataRequest request = admin.resolve(actor, id, confirmed);
        String[] parts = responseId.split(":");
        if (parts.length != RESPONSE_ID_PARTS) {
            throw ApiException.validation("Invalid response id");
        }
        UUID executionId = UUID.fromString(parts[0]);
        requireExecutionOf(id, executionId);
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_execution_responses WHERE "
                + "execution_id = ? AND service = ? AND phase = ?", Integer.class, parts[0], parts[1], parts[2]);
        if (exists == null || exists == 0) {
            throw notFound();
        }
        transaction.executeWithoutResult(tx -> {
            String noteId = note == null || note.isBlank() ? null
                    : audit.storeJustification(chain(request), note);
            jdbc.update("INSERT INTO execution_response_justifications (execution_id, service, phase, code, "
                    + "note_id, actor_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE "
                    + "code = VALUES(code), note_id = VALUES(note_id), actor_id = VALUES(actor_id), "
                    + "created_at = VALUES(created_at)", parts[0], parts[1], parts[2], code, noteId,
                    actor.id().toString(), now());
            audit.action(chain(request), "RESPONSE_JUSTIFIED", actor.id(), request.userId(), request.number(),
                    "service=" + parts[1] + ";code=" + code, note);
        });
        execution.reevaluate(executionId, actor.id());
        return executions(actor, id);
    }

    /**
     * Registers that the external recipients of the data were told (art. 16.4).
     *
     * @param actor     the administrator
     * @param id        the request
     * @param note      free text, or null
     * @param confirmed password and second factor
     */
    public void externalRecipientsNotified(Actor actor, UUID id, String note, Confirmation confirmed) {
        DataRequest request = admin.resolve(actor, id, confirmed);
        if (request.type() != DataRequestType.ERASURE && !NEEDS_ITEMS.contains(request.type())) {
            throw invalid("NO_EXTERNAL_RECIPIENTS");
        }
        step(request, actor, EXTERNAL_NOTIFIED, note, "EXTERNAL_RECIPIENTS_NOTIFIED");
        transaction.executeWithoutResult(tx -> tasks.closeFor(request.id(), actor.id(), chain(request)));
    }

    /**
     * Registers the delivery of the answer through the institutional channel.
     *
     * @param actor     the administrator
     * @param id        the request (OFFICIAL_CHANNEL, CONFIRMED_BY_ALL)
     * @param note      free text, or null
     * @param confirmed password and second factor
     */
    public void delivery(Actor actor, UUID id, String note, Confirmation confirmed) {
        DataRequest request = admin.resolve(actor, id, confirmed);
        if (!DataRequestService.OFFICIAL_CHANNEL.equals(request.responseChannel())
                || request.status() != DataRequestStatus.CONFIRMED_BY_ALL) {
            throw invalid("NOT_WAITING_FOR_DELIVERY");
        }
        step(request, actor, OFFICIAL_DELIVERY, note, "OFFICIAL_DELIVERY_REGISTERED");
    }

    /**
     * Marks as informed a request whose answer was delivered by hand.
     *
     * @param actor     the administrator
     * @param id        the request
     * @param confirmed password and second factor
     * @return the status after the step
     */
    public String informed(Actor actor, UUID id, Confirmation confirmed) {
        DataRequest request = admin.resolve(actor, id, confirmed);
        Integer delivered = jdbc.queryForObject("SELECT COUNT(*) FROM data_request_followups WHERE "
                + "data_request_id = ? AND kind = ?", Integer.class, id.toString(), OFFICIAL_DELIVERY);
        if (request.status() != DataRequestStatus.CONFIRMED_BY_ALL || delivered == null || delivered == 0) {
            throw invalid("DELIVERY_NOT_REGISTERED");
        }
        return transaction.execute(tx -> {
            DataRequest informed = lifecycle.advance(request, DataRequestAction.INFORM, actor.id(), "INFORMED");
            audit.action(chain(request), "REQUEST_INFORMED", actor.id(), request.userId(), request.number(),
                    null, null);
            return informed.status().name();
        });
    }

    private void step(DataRequest request, Actor actor, String kind, String note, String auditCode) {
        transaction.executeWithoutResult(tx -> {
            String noteId = note == null || note.isBlank() ? null
                    : audit.storeJustification(chain(request), note);
            jdbc.update("INSERT INTO data_request_followups (data_request_id, kind, done_by, done_at, note_id) "
                    + "VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE done_by = VALUES(done_by), "
                    + "done_at = VALUES(done_at), note_id = VALUES(note_id)", request.id().toString(), kind,
                    actor.id().toString(), now(), noteId);
            audit.action(chain(request), auditCode, actor.id(), request.userId(), request.number(), null, note);
        });
    }

    /**
     * The proposal of the advisor: a suggestion for the administrator, never a decision.
     *
     * @param request the request
     * @param holds   holds that touch the person
     * @return the proposal
     */
    private Proposal propose(DataRequest request, List<HoldSummary> holds) {
        List<String> reasons = new ArrayList<>();
        switch (request.type()) {
            case ERASURE -> {
                if (!holds.isEmpty()) {
                    reasons.add("HOLD_BLOCKS_ERASURE");
                    return new Proposal("APPROVE_PARTIAL", HOLD_NORM, reasons);
                }
                reasons.add("CATEGORY_C_SEALED_UNTIL_TERM");
                return new Proposal("APPROVE", null, reasons);
            }
            case RECTIFICATION, UPDATE -> {
                Integer items = jdbc.queryForObject("SELECT COUNT(*) FROM data_request_items WHERE "
                        + "data_request_id = ?", Integer.class, request.id().toString());
                if (items == null || items == 0) {
                    reasons.add("NO_ITEMS");
                    return new Proposal("REJECT", "Ley 25.326 art. 16.1", reasons);
                }
                reasons.add("ITEMS_WITH_EVIDENCE_TO_CHECK");
                return new Proposal("APPROVE", null, reasons);
            }
            default -> {
                reasons.add("STANDARD");
                return new Proposal("APPROVE", null, reasons);
            }
        }
    }

    private List<HoldSummary> holds(UUID userId) {
        return jdbc.query("SELECT id, status, reason_code FROM retention_holds WHERE user_id = ? AND status IN "
                + "('PLACING', 'ACTIVE')", (rs, n) -> new HoldSummary(rs.getString("id"), rs.getString("status"),
                rs.getString("reason_code")), userId.toString());
    }

    private static Set<String> scopeKeys(DataRequest request) {
        if (request.type() == DataRequestType.ACCESS || request.scopeDataKeys() == null
                || request.scopeDataKeys().isBlank()) {
            return Set.of();
        }
        return Set.of(request.scopeDataKeys().split(","));
    }

    private void requireExecutionOf(UUID requestId, UUID executionId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_executions WHERE id = ? AND "
                + "data_request_id = ?", Integer.class, executionId.toString(), requestId.toString());
        if (count == null || count == 0) {
            throw notFound();
        }
    }

    private static List<String> split(String csv) {
        return csv == null || csv.isBlank() ? List.of() : List.of(csv.split(","));
    }

    private static java.time.Instant instant(Object value) {
        return value == null ? null : ((LocalDateTime) value).toInstant(ZoneOffset.UTC);
    }

    private static String chain(DataRequest request) {
        return DataRequestService.chainScope(request);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static ApiException invalid(String reason) {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                "The request does not allow this now.", Map.of("reason", reason));
    }

    private static ApiException notFound() {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                "No such execution or response for this request.", Map.of());
    }
}

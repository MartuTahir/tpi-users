package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.BatchMemberResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.BatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestDecision;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.RequesterType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Erasure batches of an organization. A batch is previewed (who, who is under
 * a hold), needs two different approvers, waits in quarantine, and only then
 * runs with a strong confirmation and the typed batch number. It never covers
 * the whole institution (that is for the platform), respects a daily limit and
 * erases one person at a time through the normal request flow, so every
 * erasure keeps its request, its notices and its audit trail.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects", "PMD.GodClass",
        "PMD.ExcessiveImports", "PMD.TooManyFields", "PMD.AvoidLiteralsInIfCondition", "PMD.TooManyMethods"})
@Service
public class DataBatchService {

    /** Approvals a batch needs. */
    public static final int APPROVALS = 2;

    /** Most people in one batch. */
    public static final int MAX_MEMBERS = 500;

    /** Status: waiting for approvals. */
    public static final String PENDING_APPROVAL = "PENDING_APPROVAL";

    /** Status: approved, waiting out the quarantine. */
    public static final String QUARANTINE = "QUARANTINE";

    /** Status: running. */
    public static final String EXECUTING = "EXECUTING";

    /** Status: finished. */
    public static final String COMPLETED = "COMPLETED";

    /** Status: cancelled before it ran. */
    public static final String CANCELLED = "CANCELLED";

    /** Characters of the random part of a batch number. */
    private static final int NUMBER_CHARS = 8;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Request lifecycle. */
    private final DataRequestService lifecycle;

    /** Orchestrator. */
    private final PrivacyExecutionService execution;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /** Hours a batch waits after its second approval. */
    private final int quarantineHours;

    /** Erasures an organization may run per day through batches. */
    private final int dailyLimit;

    /**
     * @param jdbcTemplate    JDBC access
     * @param strong          strong confirmation
     * @param auditService    audit chains
     * @param publisher       events
     * @param lifecycleService request lifecycle
     * @param executions      orchestrator
     * @param transactions    transaction manager
     * @param systemClock     clock
     * @param quarantine      hours in quarantine
     * @param limit           erasures per day per organization
     */
    public DataBatchService(JdbcTemplate jdbcTemplate, PrivacyStrongConfirmation strong,
                            PrivacyAuditService auditService, PrivacyEventPublisher publisher,
                            DataRequestService lifecycleService, PrivacyExecutionService executions,
                            PlatformTransactionManager transactions, Clock systemClock,
                            @Value("${users.privacy.batches.quarantine-hours:168}") int quarantine,
                            @Value("${users.privacy.batches.daily-limit:200}") int limit) {
        this.jdbc = jdbcTemplate;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.lifecycle = lifecycleService;
        this.execution = executions;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
        this.quarantineHours = quarantine;
        this.dailyLimit = limit;
    }

    /**
     * Creates a batch and shows its preview.
     *
     * @param actor     the organization administrator
     * @param kind      MANUAL or INACTIVITY
     * @param userIds   the people
     * @param reason    why
     * @param confirmed password and second factor
     * @return the batch with its members
     */
    public BatchResponse create(Actor actor, String kind, List<UUID> userIds, String reason,
                                Confirmation confirmed) {
        requireOrganization(actor);
        if (reason == null || reason.isBlank()) {
            throw ApiException.validation("A reason is required for a batch");
        }
        String scope = actor.organizationId().toString();
        confirmation.require(actor.id(), scope, confirmed, null);
        List<UUID> members = new ArrayList<>(new LinkedHashSet<>(userIds));
        if (members.isEmpty() || members.size() > MAX_MEMBERS || members.contains(actor.id())) {
            throw ApiException.validation("A batch has between 1 and " + MAX_MEMBERS
                    + " people and never includes its creator");
        }
        for (UUID member : members) {
            Integer inScope = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ? AND organization_id = ? "
                    + "AND anonymized_at IS NULL", Integer.class, member.toString(), scope);
            if (inScope == null || inScope == 0) {
                throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                        "A person of the batch does not exist in this organization.", Map.of());
            }
        }
        Integer everyone = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE organization_id = ? AND role <> 'ADMIN' AND "
                + "anonymized_at IS NULL AND deleted_at IS NULL", Integer.class, scope);
        if (everyone != null && members.size() >= everyone) {
            throw invalid("WHOLE_INSTITUTION");
        }
        UUID id = UUID.randomUUID();
        String number = "DB-" + clock.instant().atZone(ZoneOffset.UTC).getYear() + "-"
                + id.toString().replace("-", "").substring(0, NUMBER_CHARS).toUpperCase(java.util.Locale.ROOT);
        transaction.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO data_batches (id, number, scope_key, kind, status, created_by, created_at, "
                    + "reason_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id.toString(), number, scope, kind,
                    PENDING_APPROVAL, actor.id().toString(), now(), audit.storeJustification(scope, reason));
            for (UUID member : members) {
                jdbc.update("INSERT INTO data_batch_members (batch_id, user_id, status) VALUES (?, ?, 'PENDING')",
                        id.toString(), member.toString());
            }
            audit.action(scope, "DATA_BATCH_CREATED", actor.id(), null, number,
                    "kind=" + kind + ";people=" + members.size(), reason);
            publish("DATA_BATCH_ERASURE_REQUESTED", id, number, scope);
            publish("DATA_BATCH_ERASURE_PREVIEW_READY", id, number, scope);
        });
        return view(id.toString());
    }

    /**
     * Adds an approval; the second one starts the quarantine.
     *
     * @param actor     an organization administrator other than the previous approvers
     * @param batchId   the batch
     * @param confirmed password and second factor
     * @return the batch
     */
    public BatchResponse approve(Actor actor, UUID batchId, Confirmation confirmed) {
        requireOrganization(actor);
        String scope = actor.organizationId().toString();
        confirmation.require(actor.id(), scope, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            Map<String, Object> batch = lock(batchId, scope);
            requireStatus(batch, PENDING_APPROVAL);
            Integer member = jdbc.queryForObject("SELECT COUNT(*) FROM data_batch_members WHERE batch_id = ? "
                    + "AND user_id = ?", Integer.class, batchId.toString(), actor.id().toString());
            if (member != null && member > 0) {
                throw ApiException.accessDenied();
            }
            int added = jdbc.update("INSERT IGNORE INTO data_batch_approvals (batch_id, approver_id, approved_at) "
                    + "VALUES (?, ?, ?)", batchId.toString(), actor.id().toString(), now());
            if (added == 0) {
                throw invalid("ALREADY_APPROVED_BY_YOU");
            }
            audit.action(scope, "DATA_BATCH_APPROVED", actor.id(), null, (String) batch.get("number"), null, null);
            publish("DATA_BATCH_ERASURE_APPROVED", batchId, (String) batch.get("number"), scope);
            Integer approvals = jdbc.queryForObject("SELECT COUNT(*) FROM data_batch_approvals WHERE batch_id = ?",
                    Integer.class, batchId.toString());
            if (approvals != null && approvals >= APPROVALS) {
                jdbc.update("UPDATE data_batches SET status = ?, quarantine_until = ? WHERE id = ?", QUARANTINE,
                        now().plusHours(quarantineHours), batchId.toString());
                publish("DATA_BATCH_ERASURE_QUARANTINE_STARTED", batchId, (String) batch.get("number"), scope);
            }
        });
        return view(batchId.toString());
    }

    /**
     * Cancels a batch that did not start running.
     *
     * @param actor     an organization administrator
     * @param batchId   the batch
     * @param confirmed password and second factor
     * @return the batch
     */
    public BatchResponse cancel(Actor actor, UUID batchId, Confirmation confirmed) {
        requireOrganization(actor);
        String scope = actor.organizationId().toString();
        confirmation.require(actor.id(), scope, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            Map<String, Object> batch = lock(batchId, scope);
            if (!PENDING_APPROVAL.equals(batch.get("status")) && !QUARANTINE.equals(batch.get("status"))) {
                throw invalid((String) batch.get("status"));
            }
            jdbc.update("UPDATE data_batches SET status = ? WHERE id = ?", CANCELLED, batchId.toString());
            audit.action(scope, "DATA_BATCH_CANCELLED", actor.id(), null, (String) batch.get("number"), null, null);
            publish("DATA_BATCH_ERASURE_CANCELLED", batchId, (String) batch.get("number"), scope);
        });
        return view(batchId.toString());
    }

    /**
     * Runs a batch after its quarantine, one erasure at a time.
     *
     * @param actor     the organization administrator
     * @param batchId   the batch
     * @param confirmed password, second factor and the typed batch number
     * @return the batch with what happened to each person
     */
    public BatchResponse execute(Actor actor, UUID batchId, Confirmation confirmed) {
        requireOrganization(actor);
        String scope = actor.organizationId().toString();
        confirmation.requireResolverTotp(actor.id());
        String number = jdbc.queryForList("SELECT number FROM data_batches WHERE id = ? AND scope_key = ?",
                String.class, batchId.toString(), scope).stream().findFirst().orElseThrow(DataBatchService::notFound);
        confirmation.require(actor.id(), scope, confirmed, number);
        List<String> pending = transaction.execute(tx -> {
            Map<String, Object> batch = lock(batchId, scope);
            // EXECUTING means an earlier run stopped half-way: it resumes with the people still PENDING.
            if (!EXECUTING.equals(batch.get("status"))) {
                requireStatus(batch, QUARANTINE);
                if (((LocalDateTime) batch.get("quarantine_until")).isAfter(now())) {
                    throw invalid("IN_QUARANTINE");
                }
            }
            List<String> members = jdbc.queryForList("SELECT user_id FROM data_batch_members WHERE batch_id = ? "
                    + "AND status = 'PENDING'", String.class, batchId.toString());
            Integer today = jdbc.queryForObject("SELECT COUNT(*) FROM data_batch_members m JOIN data_batches b ON "
                    + "b.id = m.batch_id WHERE b.scope_key = ? AND m.status = 'ERASED' AND b.executed_at >= ?",
                    Integer.class, scope, now().toLocalDate().atStartOfDay());
            if (today != null && today + members.size() > dailyLimit) {
                throw ApiException.privacy(UsersErrorCode.USERS_DATA_BATCH_DAILY_LIMIT, "Daily limit",
                        "The organization reached its daily erasure limit.", Map.of("daily_limit", dailyLimit));
            }
            jdbc.update("UPDATE data_batches SET status = ?, executed_at = ? WHERE id = ?", EXECUTING, now(),
                    batchId.toString());
            publish("DATA_BATCH_ERASURE_EXECUTE_REQUESTED", batchId, number, scope);
            return members;
        });
        for (String member : pending) {
            eraseOne(actor, batchId, UUID.fromString(member));
        }
        transaction.executeWithoutResult(tx -> {
            jdbc.update("UPDATE data_batches SET status = ? WHERE id = ?", COMPLETED, batchId.toString());
            audit.action(scope, "DATA_BATCH_COMPLETED", actor.id(), null, number, null, null);
            publish("DATA_BATCH_ERASURE_COMPLETED", batchId, number, scope);
        });
        return view(batchId.toString());
    }

    /**
     * @param actor the organization administrator
     * @return the batches of the organization, newest first
     */
    public List<BatchResponse> list(Actor actor) {
        requireOrganization(actor);
        return jdbc.queryForList("SELECT id FROM data_batches WHERE scope_key = ? ORDER BY created_at DESC "
                + "LIMIT 100", String.class, actor.organizationId().toString()).stream().map(this::view).toList();
    }

    /**
     * @param actor   the organization administrator
     * @param batchId the batch
     * @return the batch
     */
    public BatchResponse get(Actor actor, UUID batchId) {
        requireOrganization(actor);
        lockless(batchId, actor.organizationId().toString());
        return view(batchId.toString());
    }

    private void eraseOne(Actor actor, UUID batchId, UUID userId) {
        String status = "ERASED";
        String detail = null;
        String requestId = null;
        try {
            DataRequest request = lifecycle.create(new DataRequestService.Create(userId, actor.id(),
                    DataRequestType.ERASURE, RequesterType.SELF, DataRequestService.CHANNEL_STAFF, null, "SCREEN",
                    "es", null, "erasure batch", null));
            requestId = request.id().toString();
            request = lifecycle.verifyIdentity(request, actor.id(), DataRequestService.ADMIN_VERIFIED);
            request = lifecycle.startReview(request, actor.id());
            request = lifecycle.decide(request, actor.id(), DataRequestDecision.APPROVE, null, null, null);
            execution.execute(request, actor.id());
        } catch (ApiException e) {
            status = "FAILED";
            detail = e.getCode().name();
        } catch (RuntimeException e) {
            // One person must not leave the whole batch stuck in EXECUTING.
            status = "FAILED";
            detail = "UNEXPECTED";
        }
        String finalStatus = status;
        String finalDetail = detail;
        String finalRequest = requestId;
        transaction.executeWithoutResult(tx -> jdbc.update("UPDATE data_batch_members SET status = ?, detail = ?, "
                + "request_id = ? WHERE batch_id = ? AND user_id = ?", finalStatus, finalDetail, finalRequest,
                batchId.toString(), userId.toString()));
    }

    private Map<String, Object> lock(UUID batchId, String scope) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM data_batches WHERE id = ? AND "
                + "scope_key = ? FOR UPDATE", batchId.toString(), scope);
        if (rows.isEmpty()) {
            throw notFound();
        }
        return rows.get(0);
    }

    private void lockless(UUID batchId, String scope) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM data_batches WHERE id = ? AND scope_key = ?",
                Integer.class, batchId.toString(), scope);
        if (count == null || count == 0) {
            throw notFound();
        }
    }

    private static void requireStatus(Map<String, Object> batch, String expected) {
        if (!expected.equals(batch.get("status"))) {
            throw invalid((String) batch.get("status"));
        }
    }

    private static void requireOrganization(Actor actor) {
        if (actor.platform()) {
            throw ApiException.accessDenied();
        }
    }

    private BatchResponse view(String id) {
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM data_batches WHERE id = ?", id);
        List<BatchMemberResponse> members = jdbc.query("SELECT m.user_id, m.status, m.request_id, m.detail, "
                + "(SELECT COUNT(*) FROM retention_holds h WHERE h.user_id = m.user_id AND h.status IN "
                + "('PLACING', 'ACTIVE')) AS held FROM data_batch_members m WHERE m.batch_id = ? ORDER BY m.user_id",
                (rs, n) -> new BatchMemberResponse(rs.getString("user_id"), rs.getString("status"),
                        rs.getString("request_id"), rs.getString("detail"), rs.getInt("held") > 0), id);
        Integer approvals = jdbc.queryForObject("SELECT COUNT(*) FROM data_batch_approvals WHERE batch_id = ?",
                Integer.class, id);
        return new BatchResponse(id, (String) row.get("number"), (String) row.get("kind"),
                (String) row.get("status"), approvals == null ? 0 : approvals, APPROVALS, members,
                instant(row.get("quarantine_until")), instant(row.get("executed_at")));
    }

    private void publish(String type, UUID id, String number, String scope) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("batch_id", id.toString());
        payload.put("batch_number", number);
        payload.put("institution_id", scope);
        events.publish(type, id, UUID.fromString(scope), payload);
    }

    private static Instant instant(Object value) {
        return value == null ? null : ((LocalDateTime) value).toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static ApiException invalid(String reason) {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_BATCH_INVALID_STATE, "Invalid state",
                "The batch does not allow this action now.", Map.of("reason", reason));
    }

    private static ApiException notFound() {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                "The batch does not exist.", Map.of());
    }
}

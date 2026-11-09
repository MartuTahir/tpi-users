package ar.edu.utn.frc.tup.p4.usersservice.privacy.holds;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.HoldResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Retention holds: suspended retention of one person. A hold is PLACING until
 * every expected service acknowledged it (users acknowledges at once), then
 * ACTIVE; no erasure is ordered while one is PLACING and an ACTIVE one blocks
 * the local erasure. Releasing it re-issues the blocked executions with a new
 * execution id.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects",
        "PMD.AvoidLiteralsInIfCondition"})
@Service
public class RetentionHoldService {

    /** Status: waiting for acknowledgements. */
    public static final String PLACING = "PLACING";

    /** Status: every expected service acknowledged. */
    public static final String ACTIVE = "ACTIVE";

    /** Status: released. */
    public static final String RELEASED = "RELEASED";

    /** Hold event stored with an acknowledgement of the placement. */
    public static final String PLACED_EVENT = "PLACED";

    /** Name of this service among the expected ones. */
    private static final String SELF = "users";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Orchestrator, to re-issue blocked executions. */
    private final PrivacyExecutionService execution;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param publisher    events
     * @param executions   orchestrator
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public RetentionHoldService(JdbcTemplate jdbcTemplate, PrivacyStrongConfirmation strong,
                                PrivacyAuditService auditService, PrivacyEventPublisher publisher,
                                PrivacyExecutionService executions, PlatformTransactionManager transactions,
                                Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.execution = executions;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Places a hold on a person of the scope of the caller.
     *
     * @param actor         the administrator
     * @param userId        the person
     * @param reasonCode    why
     * @param justification free text
     * @param confirmed     password and second factor
     * @return the hold
     */
    public HoldResponse place(Actor actor, UUID userId, String reasonCode, String justification,
                              Confirmation confirmed) {
        String scope = PrivacyScope.key(actor.organizationId());
        confirmation.require(actor.id(), scope, confirmed, null);
        return transaction.execute(tx -> {
            requireInScope(userId, actor);
            return placeInTransaction(scope, userId, reasonCode, justification, actor.id());
        });
    }

    /**
     * Places a hold inside the transaction of the caller, without the
     * interactive confirmation (an accepted hold request was already
     * confirmed).
     *
     * @param scope         organization id or PLATFORM
     * @param userId        the person
     * @param reasonCode    why
     * @param justification free text
     * @param actorId       who decided
     * @return the hold
     */
    HoldResponse placeInTransaction(String scope, UUID userId, String reasonCode, String justification,
                                    UUID actorId) {
        Integer open = jdbc.queryForObject("SELECT COUNT(*) FROM retention_holds WHERE user_id = ? "
                + "AND status IN ('PLACING', 'ACTIVE')", Integer.class, userId.toString());
        if (open != null && open > 0) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                    "The person already has an open hold.", Map.of("reason", "HOLD_EXISTS"));
        }
        List<String> expected = new ArrayList<>(jdbc.queryForList("SELECT service FROM "
                + "privacy_expected_services WHERE enabled = TRUE AND integrated = TRUE ORDER BY service",
                String.class));
        if (!expected.contains(SELF)) {
            expected.add(0, SELF);
        }
        UUID id = UUID.randomUUID();
        LocalDateTime now = now();
        String justificationId = audit.storeJustification(scope, justification);
        jdbc.update("INSERT INTO retention_holds (id, user_id, scope_key, reason_code, justification_id, "
                + "status, expected_services, placed_by, placed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id.toString(), userId.toString(), scope, reasonCode, justificationId, PLACING,
                String.join(",", expected), actorId.toString(), now);
        jdbc.update("INSERT INTO retention_hold_acks (hold_id, service, hold_event, received_at) "
                + "VALUES (?, ?, ?, ?)", id.toString(), SELF, PLACED_EVENT, now);
        audit.action(scope, "RETENTION_HOLD_PLACED", actorId, userId, id.toString(),
                "reason=" + reasonCode + ";services=" + expected.size(), justification);
        if (expected.size() > 1) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("hold_id", id.toString());
            payload.put("user_id", userId.toString());
            payload.put("institution_id", scope);
            payload.put("reason_code", reasonCode);
            events.publish("RETENTION_HOLD_PLACED", userId, PrivacyScope.organization(scope), payload);
        }
        activateIfComplete(id);
        return view(id.toString());
    }

    /**
     * Records the acknowledgement of a service; the hold becomes ACTIVE when
     * every expected service acknowledged the placement. Repeats are ignored.
     *
     * @param holdId  the hold
     * @param service who acknowledges
     * @param event   PLACED, the only event that activates the hold
     * @return whether the acknowledgement was new
     */
    public boolean acknowledge(UUID holdId, String service, String event) {
        Boolean fresh = transaction.execute(tx -> {
            List<String> status = jdbc.queryForList("SELECT status FROM retention_holds WHERE id = ?",
                    String.class, holdId.toString());
            if (status.isEmpty()) {
                return false;
            }
            int inserted = jdbc.update("INSERT IGNORE INTO retention_hold_acks (hold_id, service, hold_event, "
                    + "received_at) VALUES (?, ?, ?, ?)", holdId.toString(), service, event, now());
            activateIfComplete(holdId);
            return inserted == 1;
        });
        return Boolean.TRUE.equals(fresh);
    }

    /**
     * @param holdId a hold id
     * @return the services that must acknowledge it, or empty when it does not exist
     */
    public java.util.Optional<List<String>> expectedServices(UUID holdId) {
        List<String> rows = jdbc.queryForList("SELECT expected_services FROM retention_holds WHERE id = ?",
                String.class, holdId.toString());
        return rows.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(List.of(rows.get(0).split(",")));
    }

    private void activateIfComplete(UUID holdId) {
        Map<String, Object> hold = jdbc.queryForMap("SELECT status, expected_services FROM retention_holds "
                + "WHERE id = ?", holdId.toString());
        if (!PLACING.equals(hold.get("status"))) {
            return;
        }
        List<String> acked = jdbc.queryForList("SELECT service FROM retention_hold_acks WHERE hold_id = ? "
                + "AND hold_event = ?", String.class, holdId.toString(), PLACED_EVENT);
        if (acked.containsAll(List.of(((String) hold.get("expected_services")).split(",")))) {
            jdbc.update("UPDATE retention_holds SET status = ?, activated_at = ? WHERE id = ? AND status = ?",
                    ACTIVE, now(), holdId.toString(), PLACING);
        }
    }

    /**
     * Releases a hold and re-issues the executions it blocked.
     *
     * @param actor         the administrator
     * @param holdId        the hold
     * @param justification why it is released
     * @param confirmed     password and second factor
     * @return the hold
     */
    public HoldResponse release(Actor actor, UUID holdId, String justification, Confirmation confirmed) {
        if (justification == null || justification.isBlank()) {
            throw ApiException.validation("A justification is required to release a hold");
        }
        String scope = PrivacyScope.key(actor.organizationId());
        confirmation.require(actor.id(), scope, confirmed, null);
        UUID userId = transaction.execute(tx -> {
            Map<String, Object> hold = find(holdId, scope);
            if (RELEASED.equals(hold.get("status"))) {
                throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                        "The hold is already released.", Map.of("reason", RELEASED));
            }
            UUID person = UUID.fromString((String) hold.get("user_id"));
            jdbc.update("UPDATE retention_holds SET status = ?, released_at = ? WHERE id = ?", RELEASED, now(),
                    holdId.toString());
            audit.action(scope, "RETENTION_HOLD_RELEASED", actor.id(), person, holdId.toString(), null,
                    justification);
            Map<String, Object> payload = new HashMap<>();
            payload.put("hold_id", holdId.toString());
            payload.put("user_id", person.toString());
            payload.put("institution_id", scope);
            events.publish("RETENTION_HOLD_RELEASED", person, PrivacyScope.organization(scope), payload);
            return person;
        });
        for (UUID blocked : execution.blockedExecutionsOf(userId)) {
            execution.reopen(blocked, actor.id());
        }
        return view(holdId.toString());
    }

    /**
     * @param actor the administrator
     * @return the holds of the scope of the caller, newest first
     */
    public List<HoldResponse> list(Actor actor) {
        return jdbc.queryForList("SELECT id FROM retention_holds WHERE scope_key = ? ORDER BY placed_at DESC "
                + "LIMIT 200", String.class, PrivacyScope.key(actor.organizationId())).stream()
                .map(this::view).toList();
    }

    /** @return the people with an ACTIVE hold, for the services */
    public List<String> activeUserIds() {
        return jdbc.queryForList("SELECT user_id FROM retention_holds WHERE status = ?", String.class, ACTIVE);
    }

    private Map<String, Object> find(UUID holdId, String scope) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM retention_holds WHERE id = ? "
                + "AND scope_key = ?", holdId.toString(), scope);
        if (rows.isEmpty()) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "The hold does not exist.", Map.of());
        }
        return rows.get(0);
    }

    private void requireInScope(UUID userId, Actor actor) {
        List<String> rows = jdbc.queryForList("SELECT COALESCE(organization_id, 'PLATFORM') FROM users "
                + "WHERE id = ?", String.class, userId.toString());
        if (rows.isEmpty() || !rows.get(0).equals(PrivacyScope.key(actor.organizationId()))
                || userId.equals(actor.id())) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "The person does not exist in this scope.", Map.of());
        }
    }

    private HoldResponse view(String id) {
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM retention_holds WHERE id = ?", id);
        List<String> acked = jdbc.queryForList("SELECT service FROM retention_hold_acks WHERE hold_id = ? "
                + "AND hold_event = ? ORDER BY service", String.class, id, PLACED_EVENT);
        return new HoldResponse(id, (String) row.get("user_id"), (String) row.get("reason_code"),
                (String) row.get("status"), List.of(((String) row.get("expected_services")).split(",")),
                acked, instant(row.get("placed_at")), instant(row.get("activated_at")),
                instant(row.get("released_at")));
    }

    private static Instant instant(Object value) {
        return value == null ? null : ((LocalDateTime) value).toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.privacy.holds;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.HoldRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolutionTier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolverPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Retention holds that another service asks for ({@code RETENTION_HOLD_REQUESTED}).
 * The request is acknowledged at once, becomes a task for the administrators
 * of the scope of the person, and ends accepted (a hold is placed), rejected
 * or expired. The scope comes from the person's row, never from the event.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects"})
@Service
public class HoldRequestService {

    /** Task type for the administrators. */
    public static final String TASK = "HOLD_REQUEST_REVIEW";

    /** Status: waiting for an administrator. */
    public static final String RECEIVED = "RECEIVED";

    /** Days an undecided request lives. */
    public static final int EXPIRY_DAYS = 14;

    /** Status of a request whose hold was placed. */
    private static final String ACCEPTED = "ACCEPTED";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Holds. */
    private final RetentionHoldService holds;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Tasks. */
    private final PrivacyTaskService tasks;

    /** Who holds which permission. */
    private final ResolverPolicy resolvers;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param holdService  holds
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param publisher    events
     * @param taskService  tasks
     * @param policy       who holds which permission
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public HoldRequestService(JdbcTemplate jdbcTemplate, RetentionHoldService holdService,
                              PrivacyStrongConfirmation strong, PrivacyAuditService auditService,
                              PrivacyEventPublisher publisher, PrivacyTaskService taskService,
                              ResolverPolicy policy, PlatformTransactionManager transactions,
                              Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.holds = holdService;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.tasks = taskService;
        this.resolvers = policy;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Receives a request of a service.
     *
     * @param eventId    the event, for deduplication
     * @param service    who asks
     * @param userId     the person
     * @param reasonCode why
     * @return whether it was new and about a known person
     */
    public boolean receive(UUID eventId, String service, UUID userId, String reasonCode) {
        Boolean created = transaction.execute(tx -> {
            List<String> rows = jdbc.queryForList("SELECT COALESCE(organization_id, 'PLATFORM') FROM users "
                    + "WHERE id = ?", String.class, userId.toString());
            if (rows.isEmpty()) {
                return false;
            }
            String scope = rows.get(0);
            UUID id = UUID.randomUUID();
            LocalDateTime now = now();
            int inserted = jdbc.update("INSERT IGNORE INTO retention_hold_requests (id, service, "
                    + "source_event_id, user_id, scope_key, reason_code, status, requested_at, expires_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", id.toString(), service, eventId.toString(),
                    userId.toString(), scope, reasonCode, RECEIVED, now, now.plusDays(EXPIRY_DAYS));
            if (inserted == 0) {
                return false;
            }
            audit.action(scope, "RETENTION_HOLD_REQUEST_RECEIVED", null, userId, id.toString(),
                    "service=" + service + ";reason=" + reasonCode, null);
            publish("RETENTION_HOLD_REQUEST_ACKNOWLEDGED", id, userId, scope);
            boolean platform = PrivacyScope.PLATFORM.equals(scope);
            tasks.issue(scope, TASK, id, "-", platform ? ResolutionTier.PLATFORM : ResolutionTier.ORGANIZATION,
                    resolvers.holders(scope, platform ? UsersPermissions.PLATFORM_RETENTION_WRITE
                            : UsersPermissions.RETENTION_HOLDS_WRITE, null),
                    now.plusDays(EXPIRY_DAYS).toInstant(ZoneOffset.UTC), false);
            return true;
        });
        return Boolean.TRUE.equals(created);
    }

    /**
     * Accepts a request: places the hold.
     *
     * @param actor     the administrator
     * @param requestId the hold request
     * @param message   justification for the hold
     * @param confirmed password and second factor
     * @return the request
     */
    public HoldRequestResponse accept(Actor actor, UUID requestId, String message, Confirmation confirmed) {
        if (message == null || message.isBlank()) {
            throw ApiException.validation("A justification is required to accept a hold request");
        }
        String scope = PrivacyScope.key(actor.organizationId());
        confirmation.require(actor.id(), scope, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            Map<String, Object> row = open(requestId, scope);
            UUID userId = UUID.fromString((String) row.get("user_id"));
            if (userId.equals(actor.id())) {
                throw ApiException.accessDenied();
            }
            String holdId = holds.placeInTransaction(scope, userId, (String) row.get("reason_code"), message,
                    actor.id()).id();
            decide(requestId, ACCEPTED, actor.id(), holdId);
            publish("RETENTION_HOLD_REQUEST_COMPLETED", requestId, userId, scope);
            tasks.closeFor(requestId, actor.id(), scope);
        });
        return view(requestId.toString());
    }

    /**
     * Rejects a request.
     *
     * @param actor     the administrator
     * @param requestId the hold request
     * @param message   why
     * @param confirmed password and second factor
     * @return the request
     */
    public HoldRequestResponse reject(Actor actor, UUID requestId, String message, Confirmation confirmed) {
        if (message == null || message.isBlank()) {
            throw ApiException.validation("A justification is required to reject a hold request");
        }
        String scope = PrivacyScope.key(actor.organizationId());
        confirmation.require(actor.id(), scope, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            Map<String, Object> row = open(requestId, scope);
            UUID userId = UUID.fromString((String) row.get("user_id"));
            decide(requestId, "REJECTED", actor.id(), null);
            audit.action(scope, "RETENTION_HOLD_REQUEST_REJECTED", actor.id(), userId, requestId.toString(),
                    null, message);
            publish("RETENTION_HOLD_REQUEST_REJECTED", requestId, userId, scope);
            tasks.closeFor(requestId, actor.id(), scope);
        });
        return view(requestId.toString());
    }

    /**
     * Expires the requests nobody decided.
     *
     * @return how many expired
     */
    public int expireDue() {
        List<String> due = jdbc.queryForList("SELECT id FROM retention_hold_requests WHERE status = ? "
                + "AND expires_at <= ?", String.class, RECEIVED, now());
        for (String id : due) {
            transaction.executeWithoutResult(tx -> {
                Map<String, Object> row = jdbc.queryForMap("SELECT * FROM retention_hold_requests "
                        + "WHERE id = ?", id);
                if (!RECEIVED.equals(row.get("status"))) {
                    return;
                }
                String scope = (String) row.get("scope_key");
                UUID userId = UUID.fromString((String) row.get("user_id"));
                decide(UUID.fromString(id), "EXPIRED", null, null);
                audit.action(scope, "RETENTION_HOLD_REQUEST_EXPIRED", null, userId, id, null, null);
                publish("RETENTION_HOLD_REQUEST_EXPIRED", UUID.fromString(id), userId, scope);
                tasks.closeFor(UUID.fromString(id), null, scope);
            });
        }
        return due.size();
    }

    /**
     * @param actor the administrator
     * @return the requests of the scope of the caller, newest first
     */
    public List<HoldRequestResponse> list(Actor actor) {
        return jdbc.queryForList("SELECT id FROM retention_hold_requests WHERE scope_key = ? "
                + "ORDER BY requested_at DESC LIMIT 200", String.class,
                PrivacyScope.key(actor.organizationId())).stream().map(this::view).toList();
    }

    private Map<String, Object> open(UUID requestId, String scope) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM retention_hold_requests "
                + "WHERE id = ? AND scope_key = ? FOR UPDATE", requestId.toString(), scope);
        if (rows.isEmpty()) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "The hold request does not exist.", Map.of());
        }
        if (!RECEIVED.equals(rows.get(0).get("status"))) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                    "The hold request was already decided.", Map.of("status", rows.get(0).get("status")));
        }
        return rows.get(0);
    }

    private void decide(UUID requestId, String status, UUID actorId, String holdId) {
        jdbc.update("UPDATE retention_hold_requests SET status = ?, decided_by = ?, decided_at = ?, "
                + "hold_id = ? WHERE id = ?", status, actorId == null ? null : actorId.toString(), now(),
                holdId, requestId.toString());
    }

    private void publish(String type, UUID requestId, UUID userId, String scope) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("hold_request_id", requestId.toString());
        payload.put("user_id", userId.toString());
        payload.put("institution_id", scope);
        events.publish(type, userId, PrivacyScope.organization(scope), payload);
    }

    private HoldRequestResponse view(String id) {
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM retention_hold_requests WHERE id = ?", id);
        return new HoldRequestResponse(id, (String) row.get("service"), (String) row.get("user_id"),
                (String) row.get("reason_code"), (String) row.get("status"), (String) row.get("hold_id"),
                instant(row.get("requested_at")), instant(row.get("expires_at")));
    }

    private static Instant instant(Object value) {
        return ((LocalDateTime) value).toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

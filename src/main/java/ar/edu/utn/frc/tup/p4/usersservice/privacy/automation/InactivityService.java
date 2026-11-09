package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.BatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.InactiveAccountResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Inactive accounts (F5). An administrator previews who has not signed in for
 * a number of days and issues warnings. A warning is only valid once the
 * mail service reports it delivered (SENT); it then waits out a notice period
 * and, if the person did not sign in meanwhile, expires and the account may
 * enter an erasure batch. No account enters a batch without an expired,
 * delivered warning.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects",
        "PMD.AvoidLiteralsInIfCondition", "PMD.ExcessiveImports", "PMD.TooManyMethods",
        "PMD.AvoidInstantiatingObjectsInLoops"})
@Service
public class InactivityService {

    /** Status: issued, waiting for the notice period. */
    public static final String ISSUED = "ISSUED";

    /** Status: the notice period ended with no sign-in. */
    public static final String EXPIRED = "EXPIRED";

    /** Status: the person came back. */
    public static final String CANCELLED = "CANCELLED";

    /** Status: already part of a batch. */
    public static final String BATCHED = "BATCHED";

    /** Delivery status: the mail was sent. */
    public static final String SENT = "SENT";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Batches. */
    private final DataBatchService batches;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /** Days between the warning and the expiry. */
    private final int noticeDays;

    /**
     * @param jdbcTemplate JDBC access
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param publisher    events
     * @param batchService batches
     * @param transactions transaction manager
     * @param systemClock  clock
     * @param days         days of notice
     */
    public InactivityService(JdbcTemplate jdbcTemplate, PrivacyStrongConfirmation strong,
                             PrivacyAuditService auditService, PrivacyEventPublisher publisher,
                             DataBatchService batchService, PlatformTransactionManager transactions,
                             Clock systemClock, @Value("${users.privacy.inactivity.notice-days:30}") int days) {
        this.jdbc = jdbcTemplate;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.batches = batchService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
        this.noticeDays = days;
    }

    /**
     * Accounts of the organization with no sign-in for {@code days} days, not
     * administrators, not under a hold and without an open warning.
     *
     * @param actor the organization administrator
     * @param days  days without signing in
     * @return who qualifies
     */
    public List<InactiveAccountResponse> preview(Actor actor, int days) {
        requireOrganization(actor);
        LocalDateTime limit = now().minusDays(days);
        return jdbc.query("SELECT u.id, (SELECT MAX(l.logged_in_at) FROM login_history l WHERE l.user_id = u.id) "
                + "AS last_login FROM users u WHERE u.organization_id = ? AND u.role <> 'ADMIN' AND "
                + "u.anonymized_at IS NULL AND u.deleted_at IS NULL AND u.account_status = 'ACTIVE' "
                + "AND u.created_at <= ? AND COALESCE((SELECT MAX(l.logged_in_at) FROM login_history l WHERE "
                + "l.user_id = u.id), '1970-01-01') <= ? AND NOT EXISTS (SELECT 1 FROM retention_holds h WHERE "
                + "h.user_id = u.id AND h.status IN ('PLACING', 'ACTIVE')) AND NOT EXISTS (SELECT 1 FROM "
                + "inactivity_warnings w WHERE w.user_id = u.id AND w.status IN ('ISSUED', 'EXPIRED')) "
                + "ORDER BY u.id LIMIT 500",
                (rs, n) -> new InactiveAccountResponse(rs.getString("id"),
                        rs.getObject("last_login", LocalDateTime.class) == null ? null
                                : rs.getObject("last_login", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                actor.organizationId().toString(), limit, limit);
    }

    /**
     * Issues a warning to every account the preview shows.
     *
     * @param actor     the organization administrator
     * @param days      days without signing in
     * @param confirmed password and second factor
     * @return how many warnings were issued
     */
    public int warn(Actor actor, int days, Confirmation confirmed) {
        requireOrganization(actor);
        String scope = actor.organizationId().toString();
        confirmation.require(actor.id(), scope, confirmed, null);
        List<InactiveAccountResponse> candidates = preview(actor, days);
        transaction.executeWithoutResult(tx -> {
            LocalDateTime now = now();
            for (InactiveAccountResponse candidate : candidates) {
                String id = UUID.randomUUID().toString();
                jdbc.update("INSERT INTO inactivity_warnings (id, user_id, scope_key, issued_by, issued_at, "
                        + "expires_at, status) VALUES (?, ?, ?, ?, ?, ?, ?)", id, candidate.userId(), scope,
                        actor.id().toString(), now, now.plusDays(noticeDays), ISSUED);
                Map<String, Object> payload = new HashMap<>();
                payload.put("warning_id", id);
                payload.put("user_id", candidate.userId());
                payload.put("institution_id", scope);
                payload.put("expires_at", now.plusDays(noticeDays).toInstant(ZoneOffset.UTC).toString());
                events.publish("INACTIVITY_WARNING_ISSUED", UUID.fromString(candidate.userId()),
                        actor.organizationId(), payload);
            }
            audit.action(scope, "INACTIVITY_WARNINGS_ISSUED", actor.id(), null, "days=" + days,
                    "count=" + candidates.size(), null);
        });
        return candidates.size();
    }

    /**
     * Records what the mail service reported for a warning.
     *
     * @param warningId the warning
     * @param delivery  SENT, BOUNCED or NO_EMAIL
     * @return whether the warning existed and had no delivery yet
     */
    public boolean recordDelivery(UUID warningId, String delivery) {
        Boolean updated = transaction.execute(tx -> jdbc.update("UPDATE inactivity_warnings SET delivery_status = ? "
                + "WHERE id = ? AND delivery_status IS NULL", delivery, warningId.toString()) == 1);
        return Boolean.TRUE.equals(updated);
    }

    /**
     * Closes the warnings whose notice period ended: EXPIRED when it was
     * delivered and the person did not sign in, CANCELLED when they did.
     *
     * @return how many warnings were closed
     */
    public int expireDue() {
        List<Map<String, Object>> due = jdbc.queryForList("SELECT w.id, w.user_id, w.scope_key, w.issued_at, "
                + "w.delivery_status FROM inactivity_warnings w WHERE w.status = ? AND w.expires_at <= ?",
                ISSUED, now());
        int closed = 0;
        for (Map<String, Object> warning : due) {
            LocalDateTime issued = (LocalDateTime) warning.get("issued_at");
            Integer returned = jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE user_id = ? AND "
                    + "logged_in_at > ?", Integer.class, warning.get("user_id"), issued);
            boolean cameBack = returned != null && returned > 0;
            boolean delivered = SENT.equals(warning.get("delivery_status"));
            if (!cameBack && !delivered) {
                continue;
            }
            String status = cameBack ? CANCELLED : EXPIRED;
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE inactivity_warnings SET status = ? WHERE id = ?", status, warning.get("id"));
                Map<String, Object> payload = new HashMap<>();
                payload.put("warning_id", warning.get("id"));
                payload.put("user_id", warning.get("user_id"));
                payload.put("institution_id", warning.get("scope_key"));
                events.publish(cameBack ? "INACTIVITY_WARNING_CANCELLED" : "INACTIVITY_WARNING_EXPIRED",
                        UUID.fromString((String) warning.get("user_id")),
                        UUID.fromString((String) warning.get("scope_key")), payload);
            });
            closed++;
        }
        return closed;
    }

    /**
     * Puts every account with an expired, delivered warning into an erasure
     * batch, which still needs its two approvals and its quarantine.
     *
     * @param actor     the organization administrator
     * @param confirmed password and second factor
     * @return the batch
     */
    public BatchResponse createBatch(Actor actor, Confirmation confirmed) {
        requireOrganization(actor);
        String scope = actor.organizationId().toString();
        List<UUID> users = jdbc.queryForList("SELECT user_id FROM inactivity_warnings WHERE scope_key = ? AND "
                + "status = ? AND delivery_status = ? ORDER BY user_id LIMIT 500", String.class, scope, EXPIRED,
                SENT).stream().map(UUID::fromString).toList();
        if (users.isEmpty()) {
            throw ApiException.validation("No account has an expired, delivered warning");
        }
        BatchResponse batch = batches.create(actor, "INACTIVITY", users, "Inactive accounts after a delivered "
                + "warning", confirmed);
        transaction.executeWithoutResult(tx -> {
            for (UUID user : users) {
                jdbc.update("UPDATE inactivity_warnings SET status = ? WHERE scope_key = ? AND user_id = ? AND "
                        + "status = ? AND delivery_status = ?", BATCHED, scope, user.toString(), EXPIRED, SENT);
            }
        });
        return batch;
    }

    private static void requireOrganization(Actor actor) {
        if (actor.platform()) {
            throw ApiException.accessDenied();
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

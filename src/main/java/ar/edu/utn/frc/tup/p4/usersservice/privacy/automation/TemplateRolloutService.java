package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Follows a published retention template until every integrated service
 * applied it: {@code RETENTION_TEMPLATE_ROLLOUT_COMPLETED} when they all did,
 * {@code RETENTION_TEMPLATE_ROLLOUT_FAILED} when some are still silent after
 * the allowed time. Each outcome is announced once.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class TemplateRolloutService {

    /** Marks the rollout as announced complete. */
    private static final String DONE = "*";

    /** Marks the rollout as announced failed. */
    private static final String FAILED = "!";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param publisher    events
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public TemplateRolloutService(JdbcTemplate jdbcTemplate, PrivacyEventPublisher publisher,
                                  PlatformTransactionManager transactions, Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.events = publisher;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * @param service a service name
     * @return whether it is one of the integrated services the rollout waits for
     */
    public boolean isWaitedFor(String service) {
        return integrated().contains(service);
    }

    /**
     * Records that a service applied a template.
     *
     * @param templateId the template
     * @param service    who applied it
     * @return whether the template exists and the answer was new
     */
    public boolean recordApplied(UUID templateId, String service) {
        Boolean fresh = transaction.execute(tx -> {
            Optional<String> scope = jdbc.queryForList("SELECT scope_key FROM retention_templates WHERE id = ?",
                    String.class, templateId.toString()).stream().findFirst();
            if (scope.isEmpty()) {
                return false;
            }
            int inserted = jdbc.update("INSERT IGNORE INTO retention_template_rollouts (template_id, service, "
                    + "applied_at) VALUES (?, ?, ?)", templateId.toString(), service, now());
            if (inserted == 1 && missing(templateId).isEmpty() && announce(templateId, DONE)) {
                publish("RETENTION_TEMPLATE_ROLLOUT_COMPLETED", templateId, scope.get(), List.of());
            }
            return inserted == 1;
        });
        return Boolean.TRUE.equals(fresh);
    }

    /**
     * Announces the failure of the rollouts that stayed incomplete too long.
     *
     * @param after how long a published template may wait for the services
     * @return how many rollouts were announced as failed
     */
    public int failStale(Duration after) {
        List<Map<String, Object>> stale = jdbc.queryForList("SELECT id, scope_key FROM retention_templates WHERE "
                + "status = 'PUBLISHED' AND published_at <= ? AND id NOT IN (SELECT template_id FROM "
                + "retention_template_rollouts WHERE service IN ('*', '!'))", now().minus(after));
        int failed = 0;
        for (Map<String, Object> template : stale) {
            UUID id = UUID.fromString((String) template.get("id"));
            List<String> missing = missing(id);
            if (!missing.isEmpty()) {
                transaction.executeWithoutResult(tx -> {
                    if (announce(id, FAILED)) {
                        publish("RETENTION_TEMPLATE_ROLLOUT_FAILED", id, (String) template.get("scope_key"), missing);
                    }
                });
                failed++;
            }
        }
        return failed;
    }

    private List<String> missing(UUID templateId) {
        List<String> applied = jdbc.queryForList("SELECT service FROM retention_template_rollouts WHERE "
                + "template_id = ?", String.class, templateId.toString());
        return integrated().stream().filter(service -> !applied.contains(service)).toList();
    }

    private List<String> integrated() {
        return jdbc.queryForList("SELECT service FROM privacy_expected_services WHERE enabled = TRUE AND "
                + "integrated = TRUE AND service <> 'users' ORDER BY service", String.class);
    }

    private boolean announce(UUID templateId, String marker) {
        return jdbc.update("INSERT IGNORE INTO retention_template_rollouts (template_id, service, applied_at) "
                + "VALUES (?, ?, ?)", templateId.toString(), marker, now()) == 1;
    }

    private void publish(String type, UUID templateId, String scope, List<String> missing) {
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("template_id", templateId.toString());
        payload.put("institution_id", scope);
        if (!missing.isEmpty()) {
            payload.put("missing_services", missing);
        }
        events.publish(type, templateId, PrivacyScope.organization(scope), payload);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

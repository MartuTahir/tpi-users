package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence.EvidenceService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The retention sweep (phase EXPIRY): physically removes what already passed
 * its term. Dissociated B rows (those with {@code purge_after}) go when their
 * date passes; sealed identities (category C) go when {@code retain_until}
 * passes, unless the person is under a retention hold. A dry run reports the
 * counts and touches nothing. Every run is audited and announced.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class RetentionSweepService {

    /** B tables with a purge date: table name. */
    private static final String[] PURGEABLE = {"login_history", "user_profile_details_audit"};

    /** Evidence files. */
    private final EvidenceService evidence;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param auditService audit chains
     * @param publisher    events
     * @param transactions transaction manager
     * @param systemClock  clock
     * @param evidenceService evidence files
     */
    public RetentionSweepService(JdbcTemplate jdbcTemplate, PrivacyAuditService auditService,
                                 PrivacyEventPublisher publisher, PlatformTransactionManager transactions,
                                 Clock systemClock, EvidenceService evidenceService) {
        this.evidence = evidenceService;
        this.jdbc = jdbcTemplate;
        this.audit = auditService;
        this.events = publisher;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Runs the sweep.
     *
     * @param dryRun true to count only
     * @param actorId who asked, or null for the schedule
     * @return rows removed (or that would be removed) per table
     */
    public Map<String, Integer> run(boolean dryRun, UUID actorId) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        UUID sweepId = UUID.randomUUID();
        if (!dryRun) {
            transaction.executeWithoutResult(tx -> publish("RETENTION_SWEEP_STARTED", sweepId, null));
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        try {
            for (String table : PURGEABLE) {
                counts.put(table, dryRun ? count("SELECT COUNT(*) FROM " + table + " WHERE purge_after IS NOT NULL "
                        + "AND purge_after <= ?", now) : delete("DELETE FROM " + table + " WHERE purge_after "
                        + "IS NOT NULL AND purge_after <= ?", now));
            }
            String expiredIdentities = " FROM user_identity_sealed WHERE retain_until <= ? AND user_id NOT IN "
                    + "(SELECT user_id FROM retention_holds WHERE status IN ('PLACING', 'ACTIVE'))";
            // The evidence of a request goes with the identity: both are category C.
            counts.put("privacy_evidence", dryRun ? count("SELECT COUNT(*) FROM privacy_evidence WHERE owner_user_id IN "
                    + "(SELECT user_id" + expiredIdentities + ")", now)
                    : evidence.deleteOf(jdbc.queryForList("SELECT user_id" + expiredIdentities, String.class, now)));
            counts.put("user_identity_sealed", dryRun ? count("SELECT COUNT(*)" + expiredIdentities, now)
                    : delete("DELETE" + expiredIdentities, now));
        } catch (RuntimeException e) {
            if (!dryRun) {
                transaction.executeWithoutResult(tx -> publish("RETENTION_SWEEP_FAILED", sweepId, null));
            }
            throw e;
        }
        if (!dryRun) {
            transaction.executeWithoutResult(tx -> {
                audit.action(PrivacyScope.PLATFORM, "RETENTION_SWEEP", actorId, null, sweepId.toString(),
                        counts.toString(), null);
                publish("RETENTION_SWEEP_COMPLETED", sweepId, counts);
            });
        }
        return counts;
    }

    private int count(String sql, LocalDateTime now) {
        Integer value = jdbc.queryForObject(sql, Integer.class, now);
        return value == null ? 0 : value;
    }

    private int delete(String sql, LocalDateTime now) {
        return transaction.execute(tx -> jdbc.update(sql, now));
    }

    private void publish(String type, UUID sweepId, Map<String, Integer> counts) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("sweep_id", sweepId.toString());
        if (counts != null) {
            payload.put("counts", counts);
        }
        events.publish(type, sweepId, null, payload);
    }
}

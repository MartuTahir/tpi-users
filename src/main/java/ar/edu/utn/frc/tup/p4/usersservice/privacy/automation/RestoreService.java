package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger.LedgerRehydrator;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Runs, on demand, what the rehydrator does at start: after a restore from an
 * old backup, the erasures remembered by the ledger bucket are applied again.
 * The platform administrator confirms with password, second factor and the
 * typed word RESTORE; the run is recorded, audited and announced.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class RestoreService {

    /** Word the administrator types. */
    public static final String TYPED_SCOPE = "RESTORE";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Does the work. */
    private final LedgerRehydrator rehydrator;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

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
     * @param ledgerRehydrator does the work
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param publisher    events
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public RestoreService(JdbcTemplate jdbcTemplate, LedgerRehydrator ledgerRehydrator,
                          PrivacyStrongConfirmation strong, PrivacyAuditService auditService,
                          PrivacyEventPublisher publisher, PlatformTransactionManager transactions,
                          Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.rehydrator = ledgerRehydrator;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Applies the ledger again.
     *
     * @param actor     the platform administrator
     * @param confirmed password, second factor and the typed word
     * @return how many people were erased again
     */
    public int run(Actor actor, Confirmation confirmed) {
        confirmation.requireResolverTotp(actor.id());
        confirmation.require(actor.id(), PrivacyScope.PLATFORM, confirmed, TYPED_SCOPE);
        UUID id = UUID.randomUUID();
        transaction.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO privacy_restores (id, status, started_by, started_at) VALUES (?, 'RUNNING', "
                    + "?, ?)", id.toString(), actor.id().toString(), now());
            publish("RESTORE_STARTED", id, null);
        });
        try {
            int reapplied = rehydrator.rehydrate();
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE privacy_restores SET status = 'COMPLETED', finished_at = ?, reapplied = ? "
                        + "WHERE id = ?", now(), reapplied, id.toString());
                audit.action(PrivacyScope.PLATFORM, "RESTORE_COMPLETED", actor.id(), null, id.toString(),
                        "reapplied=" + reapplied, null);
                publish("RESTORE_COMPLETED", id, reapplied);
            });
            return reapplied;
        } catch (RuntimeException e) {
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE privacy_restores SET status = 'FAILED', finished_at = ? WHERE id = ?", now(),
                        id.toString());
                publish("RESTORE_FAILED", id, null);
            });
            throw e;
        }
    }

    private void publish(String type, UUID id, Integer reapplied) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("restore_id", id.toString());
        if (reapplied != null) {
            payload.put("reapplied", reapplied);
        }
        events.publish(type, id, null, payload);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

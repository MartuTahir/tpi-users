package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyChainVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Removes the oldest entries of a privacy chain once they are past the
 * retention of the audit trail, leaving an anchor so the rest still verifies.
 * Only entries older than {@code users.privacy.chain-retention-days} can go;
 * the platform administrator confirms with the typed chain key.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class ChainTruncationService {

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Does the truncation. */
    private final PrivacyChainVerifier verifier;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /** Days an entry must be old before it can go. */
    private final int retentionDays;

    /**
     * @param jdbcTemplate  JDBC access
     * @param chainVerifier does the truncation
     * @param strong        strong confirmation
     * @param auditService  audit chains
     * @param transactions  transaction manager
     * @param systemClock   clock
     * @param days          minimum age of a removable entry
     */
    public ChainTruncationService(JdbcTemplate jdbcTemplate, PrivacyChainVerifier chainVerifier,
                                  PrivacyStrongConfirmation strong, PrivacyAuditService auditService,
                                  PlatformTransactionManager transactions, Clock systemClock,
                                  @Value("${users.privacy.chain-retention-days:1826}") int days) {
        this.jdbc = jdbcTemplate;
        this.verifier = chainVerifier;
        this.confirmation = strong;
        this.audit = auditService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
        this.retentionDays = days;
    }

    /**
     * Truncates a chain up to a sequence number.
     *
     * @param actor     the platform administrator
     * @param table     which chain table
     * @param scopeKey  organization id or PLATFORM
     * @param upToSeq   last sequence number to remove
     * @param confirmed password, second factor and the typed chain key
     * @return how many entries were removed
     */
    public int truncate(Actor actor, ChainTable table, String scopeKey, long upToSeq, Confirmation confirmed) {
        String chainKey = table.chainKey(scopeKey);
        confirmation.requireResolverTotp(actor.id());
        confirmation.require(actor.id(), PrivacyScope.PLATFORM, confirmed, chainKey);
        List<LocalDateTime> created = jdbc.queryForList("SELECT created_at FROM " + table.table()
                + " WHERE chain_key = ? AND seq = ?", LocalDateTime.class, chainKey, upToSeq);
        LocalDateTime limit = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(retentionDays);
        if (created.isEmpty() || created.get(0).isAfter(limit)) {
            throw ApiException.privacy(UsersErrorCode.USERS_RETENTION_TERM_REFUSED, "Term refused",
                    "That entry is not past the retention of the audit trail.",
                    Map.of("retention_days", retentionDays));
        }
        Integer removed = transaction.execute(tx -> {
            int count = verifier.truncatePrefix(table, scopeKey, upToSeq);
            audit.action(PrivacyScope.PLATFORM, "CHAIN_TRUNCATED", actor.id(), null, chainKey,
                    "up_to_seq=" + upToSeq + ";removed=" + count, null);
            return count;
        });
        return removed == null ? 0 : removed;
    }
}

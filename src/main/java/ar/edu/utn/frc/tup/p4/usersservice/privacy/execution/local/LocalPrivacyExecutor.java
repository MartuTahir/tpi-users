package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import ar.edu.utn.frc.tup.p4.privacy.util.Anonymizer;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AuthPersonalDataPort;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyChainWriter;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.BannerService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Erases the data of users-service for one person, by category, driven by the
 * inventory. Category A goes physically and at once (rows, storage objects,
 * Redis keys, the credentials); B is dissociated and carries a purge date; C
 * is sealed and the row pseudonymized (the account stays deactivated and can
 * never authenticate); D has nothing personal. Each category runs in its own
 * transaction and every step is idempotent, so a retry after a crash finishes
 * the job.
 */
// Javadoc keeps one line per @param; one coordinator for the local erasure.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects", "PMD.TooManyFields"})
@Service
public class LocalPrivacyExecutor {

    /** Name of this service in the execution snapshot. */
    public static final String SERVICE = "users";

    /** Days a category C term lasts when the template has none. */
    private static final long DEFAULT_C_DAYS = 1826;

    /** Marker that no password can ever match. */
    private static final String UNUSABLE_PASSWORD_PREFIX = "!erased-";

    /** Raw SQL. */
    private final JdbcTemplate jdbc;

    /** The A and B steps. */
    private final PersonalDataSqlEraser eraser;

    /** Cleans the audit copies. */
    private final AuditHistoryScrubber scrubber;

    /** Seals the identity. */
    private final IdentitySealer sealer;

    /** Ephemeral auth data. */
    private final AuthPersonalDataPort authPort;

    /** Avatar object. */
    private final AvatarService avatars;

    /** Banner object. */
    private final BannerService banners;

    /** One transaction per category. */
    private final TransactionTemplate transaction;

    /** Terms. */
    private final RetentionTemplateService templates;

    /** Ledger chain. */
    private final PrivacyChainWriter chains;

    /** Outbox. */
    private final AccountEventPublisher events;

    /** Topics. */
    private final KafkaTopicsProperties topics;

    /** Directory event. */
    private final UserUpsertedPublisher upserted;

    /** Accounts. */
    private final UserRepository users;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate raw SQL
     * @param sqlEraser    the A and B steps
     * @param auditScrubber cleans the audit copies
     * @param identitySealer seals the identity
     * @param authDoor     ephemeral auth data
     * @param avatarService avatar object
     * @param bannerService banner object
     * @param transactions transaction manager
     * @param templateService terms
     * @param chainWriter  ledger chain
     * @param eventPublisher outbox
     * @param topicProperties topics
     * @param upsertedPublisher directory event
     * @param userRepository accounts
     * @param timeSource   clock
     */
    public LocalPrivacyExecutor(JdbcTemplate jdbcTemplate, PersonalDataSqlEraser sqlEraser,
                                AuditHistoryScrubber auditScrubber, IdentitySealer identitySealer,
                                AuthPersonalDataPort authDoor, AvatarService avatarService,
                                BannerService bannerService, PlatformTransactionManager transactions,
                                RetentionTemplateService templateService, PrivacyChainWriter chainWriter,
                                AccountEventPublisher eventPublisher, KafkaTopicsProperties topicProperties,
                                UserUpsertedPublisher upsertedPublisher, UserRepository userRepository,
                                Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.eraser = sqlEraser;
        this.scrubber = auditScrubber;
        this.sealer = identitySealer;
        this.authPort = authDoor;
        this.avatars = avatarService;
        this.banners = bannerService;
        this.transaction = new TransactionTemplate(transactions);
        this.templates = templateService;
        this.chains = chainWriter;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.upserted = upsertedPublisher;
        this.users = userRepository;
        this.clock = timeSource;
    }

    /**
     * Categories A and B: what can go now. The account is deactivated and its
     * credentials are gone, so nobody can sign in from here on.
     *
     * @param userId the person
     * @return rows removed or dissociated per table
     */
    public Map<String, Integer> eraseAandB(UUID userId) {
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class,
                userId.toString());
        deleteObjectsQuietly(userId);
        int ephemeral = authPort.eraseEphemeralData(userId);
        Map<String, Integer> counts = new LinkedHashMap<>();
        transaction.executeWithoutResult(status -> {
            counts.putAll(eraser.apply('A', userId, email));
            jdbc.update("UPDATE users SET password_hash = ?, secondary_email = NULL, "
                    + "secondary_email_verified = FALSE, google_sub = NULL, google_email = NULL, "
                    + "github_username = NULL, avatar_ref = NULL, banner_ref = NULL, "
                    + "account_status = 'DEACTIVATED', deleted_at = COALESCE(deleted_at, NOW(6)) "
                    + "WHERE id = ?", UNUSABLE_PASSWORD_PREFIX + UUID.randomUUID(), userId.toString());
        });
        transaction.executeWithoutResult(status -> {
            counts.putAll(eraser.apply('B', userId, email));
            counts.put("outbox_events", jdbc.update("UPDATE outbox_events SET payload = "
                    + "CAST('{\"redacted\": true}' AS JSON) WHERE aggregate_id = ? "
                    + "AND status IN ('PARKED', 'FAILED')", userId.toString()));
        });
        counts.put("redis", ephemeral);
        return counts;
    }

    /**
     * Category C: seals the identity, retires the student number, replaces the
     * name and e-mail by their pseudonyms and writes the ledger. Idempotent.
     *
     * @param userId        the person
     * @param dataRequestId the request, for the ledger
     * @param executionId   the execution, for the ledger
     * @param actorId       who executed it, for the deactivation event
     * @return whether this call sealed the person (false: already sealed)
     */
    public boolean sealAndPseudonymize(UUID userId, UUID dataRequestId, UUID executionId, UUID actorId) {
        return sealAndPseudonymize(userId, dataRequestId, executionId, actorId, true);
    }

    /**
     * Applies again an erasure already recorded in the ledger (after a restore):
     * erases A and B, seals and pseudonymizes, and does not write a second entry.
     *
     * @param userId        the person
     * @param dataRequestId the request of the original erasure, or null
     * @param executionId   the execution of the original erasure, or null
     * @return whether the person was still there to erase
     */
    public boolean reapply(UUID userId, UUID dataRequestId, UUID executionId) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ? AND anonymized_at IS NULL",
                Integer.class, userId.toString()) == 0) {
            return false;
        }
        eraseAandB(userId);
        return sealAndPseudonymize(userId, dataRequestId, executionId, null, false);
    }

    private boolean sealAndPseudonymize(UUID userId, UUID dataRequestId, UUID executionId, UUID actorId,
                                        boolean writeLedger) {
        Boolean[] sealedNow = {false};
        transaction.executeWithoutResult(status -> {
            String scopeKey = scopeOf(userId);
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            LocalDateTime retainUntil = now.plusDays(identityTermDays(scopeKey));
            if (sealer.seal(userId, scopeKey, retainUntil, now) == null) {
                return;
            }
            String firstNames = "Usuario";
            String lastNames = Anonymizer.label(userId.toString()).substring(firstNames.length() + 1);
            String email = Anonymizer.erasedEmail(userId.toString());
            jdbc.update("UPDATE users SET first_names = ?, last_names = ?, email = ?, legajo = NULL, "
                    + "anonymized_at = ?, data_under_review_at = NULL WHERE id = ?", firstNames, lastNames,
                    email, now, userId.toString());
            scrubber.scrub(userId, firstNames, lastNames, email);
            Map<String, String> ledger = new LinkedHashMap<>();
            ledger.put("user_id", userId.toString());
            ledger.put("data_request_id", dataRequestId == null ? null : dataRequestId.toString());
            ledger.put("execution_id", executionId == null ? null : executionId.toString());
            ledger.put("categories", "ABC");
            if (writeLedger) {
                chains.append(ChainTable.LEDGER, scopeKey, ledger);
            }
            sealedNow[0] = true;
        });
        if (sealedNow[0]) {
            publishTransition(userId, actorId);
        }
        return sealedNow[0];
    }

    private void publishTransition(UUID userId, UUID actorId) {
        transaction.executeWithoutResult(status -> users.findById(userId).ifPresent(user -> {
            events.publish(topics.usersEvents(), userId.toString(), "ACCOUNT_DEACTIVATED", 1, "user", userId,
                    new UserService.AccountDeactivatedPayload(userId.toString(), user.getRole().name(),
                            actorId == null ? userId.toString() : actorId.toString(),
                            user.getDeletedAt().toString()));
            upserted.publish(user);
        }));
    }

    private void deleteObjectsQuietly(UUID userId) {
        try {
            avatars.delete(userId);
        } catch (RuntimeException e) {
            // Already gone, or the account is not active any more: the row column is cleared below.
            jdbc.update("UPDATE users SET avatar_ref = NULL WHERE id = ?", userId.toString());
        }
        try {
            banners.delete(userId);
        } catch (RuntimeException e) {
            jdbc.update("UPDATE users SET banner_ref = NULL WHERE id = ?", userId.toString());
        }
    }

    private String scopeOf(UUID userId) {
        String organization = jdbc.queryForObject("SELECT organization_id FROM users WHERE id = ?",
                String.class, userId.toString());
        return organization == null ? PrivacyScope.PLATFORM : organization;
    }

    private long identityTermDays(String scopeKey) {
        return templates.current(scopeKey).terms().stream()
                .filter(term -> "users.identity".equals(term.dataKey()))
                .mapToLong(term -> term.termDays()).findFirst().orElse(DEFAULT_C_DAYS);
    }
}

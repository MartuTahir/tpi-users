package ar.edu.utn.frc.tup.p4.usersservice.privacy.objections;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AiConsentResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ObjectionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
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
 * Objections to a processing function and the consent to send data to
 * external AI providers. The seeded functions are applied at once: the person
 * decides, after a strong confirmation, and the services are told by event.
 * The AI transfer has a single source of truth, {@code ai_transfer_consents}:
 * nobody has consented until they say so, and objecting is revoking.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class ObjectionService {

    /** JDBC access. */
    private final JdbcTemplate jdbc;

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
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param publisher    events
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public ObjectionService(JdbcTemplate jdbcTemplate, PrivacyStrongConfirmation strong,
                            PrivacyAuditService auditService, PrivacyEventPublisher publisher,
                            PlatformTransactionManager transactions, Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.confirmation = strong;
        this.audit = auditService;
        this.events = publisher;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * @param userId   the person
     * @param function a function code
     * @return whether the person objects to it
     */
    public ObjectionResponse get(UUID userId, String function) {
        requireApplicableAtOnce(function);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT active, updated_at FROM privacy_objections "
                + "WHERE user_id = ? AND function_code = ?", userId.toString(), function);
        return rows.isEmpty() ? new ObjectionResponse(function, false, null)
                : new ObjectionResponse(function, Boolean.TRUE.equals(rows.get(0).get("active")),
                instant(rows.get(0).get("updated_at")));
    }

    /**
     * Sets an objection.
     *
     * @param userId    the person
     * @param scopeKey  organization id or PLATFORM
     * @param function  a function applied at once
     * @param active    true to object, false to lift
     * @param confirmed password and second factor
     * @return the new state
     */
    public ObjectionResponse set(UUID userId, String scopeKey, String function, boolean active,
                                 Confirmation confirmed) {
        requireApplicableAtOnce(function);
        confirmation.require(userId, scopeKey, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO privacy_objections (user_id, function_code, active, updated_at) "
                    + "VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE active = VALUES(active), "
                    + "updated_at = VALUES(updated_at)", userId.toString(), function, active, now());
            audit.action(scopeKey, active ? "OBJECTION_APPLIED" : "OBJECTION_LIFTED", userId, userId, function,
                    null, null);
            Map<String, Object> payload = new HashMap<>();
            payload.put("user_id", userId.toString());
            payload.put("institution_id", scopeKey);
            payload.put("function_code", function);
            events.publish(active ? "PROCESSING_OBJECTION_REQUESTED" : "PROCESSING_OBJECTION_LIFT_REQUESTED",
                    userId, PrivacyScope.organization(scopeKey), payload);
        });
        return get(userId, function);
    }

    /**
     * @param userId the person
     * @return their AI transfer consent; false until they grant it
     */
    public AiConsentResponse aiConsent(UUID userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT granted, updated_at FROM "
                + "ai_transfer_consents WHERE user_id = ?", userId.toString());
        return rows.isEmpty() ? new AiConsentResponse(false, null)
                : new AiConsentResponse(Boolean.TRUE.equals(rows.get(0).get("granted")),
                instant(rows.get(0).get("updated_at")));
    }

    /**
     * Grants or revokes the AI transfer.
     *
     * @param userId    the person
     * @param scopeKey  organization id or PLATFORM
     * @param granted   true to allow it
     * @param confirmed password and second factor
     * @return the new state
     */
    public AiConsentResponse changeAiConsent(UUID userId, String scopeKey, boolean granted,
                                          Confirmation confirmed) {
        confirmation.require(userId, scopeKey, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO ai_transfer_consents (user_id, granted, updated_at) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE granted = VALUES(granted), updated_at = VALUES(updated_at)",
                    userId.toString(), granted, now());
            audit.action(scopeKey, granted ? "AI_TRANSFER_CONSENT_GRANTED" : "AI_TRANSFER_CONSENT_REVOKED",
                    userId, userId, "AI_TRANSFER", null, null);
            Map<String, Object> payload = new HashMap<>();
            payload.put("user_id", userId.toString());
            payload.put("institution_id", scopeKey);
            events.publish(granted ? "AI_TRANSFER_CONSENT_GRANTED" : "AI_TRANSFER_CONSENT_REVOKED", userId,
                    PrivacyScope.organization(scopeKey), payload);
        });
        return aiConsent(userId);
    }

    private void requireApplicableAtOnce(String function) {
        Integer known = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_objectable_functions WHERE "
                + "function_code = ? AND applied_at_once = TRUE", Integer.class, function);
        if (known == null || known == 0) {
            throw ApiException.validation("Unknown function: " + function);
        }
    }

    private static Instant instant(Object value) {
        return value == null ? null : ((LocalDateTime) value).toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

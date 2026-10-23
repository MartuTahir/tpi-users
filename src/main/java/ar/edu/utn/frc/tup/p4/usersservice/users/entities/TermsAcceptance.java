package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One entry of a user's terms-acceptance history (DEC-T13): {@code ACCEPTED}
 * or {@code REVOKED}. Append-only, same shape as {@link LoginHistory}: there
 * is no update method and no audit-history table, because a row never
 * changes after it is written.
 */
@Entity
@Table(name = "terms_acceptances")
public class TermsAcceptance extends BaseSoftDeletableEntity {

    /** The user this event belongs to. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)", updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** The version this event concerns. */
    @Column(name = "version_code", updatable = false)
    private String versionCode;

    /** Whether this event accepted or revoked the version. */
    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", updatable = false)
    private TermsAcceptanceEventType eventType;

    /** When the event happened. */
    @Column(name = "occurred_at", updatable = false)
    private Instant occurredAt;

    /**
     * JPA only: rows are created through {@link #accepted}/{@link #revoked}.
     */
    protected TermsAcceptance() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Records that a user accepted a terms version.
     *
     * @param userId the user who accepted
     * @param versionCode the version accepted
     * @param occurredAt when the acceptance happened
     * @return the new row, not yet persisted
     */
    public static TermsAcceptance accepted(UUID userId, String versionCode, Instant occurredAt) {
        return create(userId, versionCode, TermsAcceptanceEventType.ACCEPTED, occurredAt);
    }

    /**
     * Records that a user revoked their acceptance (DEC-T10).
     *
     * @param userId the user who revoked
     * @param versionCode the version that was revoked
     * @param occurredAt when the revocation happened
     * @return the new row, not yet persisted
     */
    public static TermsAcceptance revoked(UUID userId, String versionCode, Instant occurredAt) {
        return create(userId, versionCode, TermsAcceptanceEventType.REVOKED, occurredAt);
    }

    /**
     * Records that an early acceptance lost its effect: its launch was cancelled.
     *
     * @param userId the user whose early acceptance was voided
     * @param versionCode the version whose launch was cancelled
     * @param occurredAt when the launch was cancelled
     * @return the new row, not yet persisted
     */
    public static TermsAcceptance cancelled(UUID userId, String versionCode, Instant occurredAt) {
        return create(userId, versionCode, TermsAcceptanceEventType.CANCELLED, occurredAt);
    }

    private static TermsAcceptance create(UUID userId, String versionCode,
                                          TermsAcceptanceEventType eventType, Instant occurredAt) {
        TermsAcceptance a = new TermsAcceptance();
        a.setId(UUID.randomUUID());
        a.userId = Objects.requireNonNull(userId, "userId is required");
        a.versionCode = Objects.requireNonNull(versionCode, "versionCode is required");
        a.eventType = eventType;
        a.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt is required");
        Instant now = Instant.now();
        a.setCreatedAt(now);
        a.setUpdatedAt(now);
        return a;
    }

    /** @return the user this event belongs to */
    public UUID getUserId() {
        return userId;
    }

    /** @return the version this event concerns */
    public String getVersionCode() {
        return versionCode;
    }

    /** @return whether this event accepted or revoked the version */
    public TermsAcceptanceEventType getEventType() {
        return eventType;
    }

    /** @return when the event happened */
    public Instant getOccurredAt() {
        return occurredAt;
    }
}

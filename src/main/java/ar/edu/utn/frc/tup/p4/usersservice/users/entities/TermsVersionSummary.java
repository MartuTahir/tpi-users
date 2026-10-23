package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * The short change summary of one {@link TermsVersion}, in one locale
 * (DEC-T09/T16). Not per-role: the same summary is shown to every role.
 * Rows are immutable and have no audit history of their own, for the same
 * reason as {@link TermsVersionSection}.
 */
@Entity
@Table(name = "terms_version_summaries")
public class TermsVersionSummary {

    /** Surrogate primary key. */
    @Id
    @Column(name = "id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** The version this summary belongs to. */
    @Column(name = "terms_version_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID termsVersionId;

    /** BCP-47-ish locale tag, e.g. {@code es} or {@code en}. */
    @Column(name = "locale")
    private String locale;

    /** The 2-3 line change summary. */
    @Column(name = "summary")
    private String summary;

    /** Instant this row was written. */
    @Column(name = "created_at")
    private Instant createdAt;

    /**
     * JPA only: rows are created through {@link #create}.
     */
    protected TermsVersionSummary() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates a new summary row.
     *
     * @param termsVersionId the version this summary belongs to
     * @param locale the locale this text is written in
     * @param summary the short change summary
     * @return the new row, not yet persisted
     */
    public static TermsVersionSummary create(UUID termsVersionId, String locale, String summary) {
        TermsVersionSummary s = new TermsVersionSummary();
        s.id = UUID.randomUUID();
        s.termsVersionId = termsVersionId;
        s.locale = locale;
        s.summary = summary;
        s.createdAt = Instant.now();
        return s;
    }

    /** @return the surrogate primary key */
    public UUID getId() {
        return id;
    }

    /** @return the version this summary belongs to */
    public UUID getTermsVersionId() {
        return termsVersionId;
    }

    /** @return the locale this text is written in */
    public String getLocale() {
        return locale;
    }

    /** @return the short change summary */
    public String getSummary() {
        return summary;
    }

    /** @return when this row was written */
    public Instant getCreatedAt() {
        return createdAt;
    }
}

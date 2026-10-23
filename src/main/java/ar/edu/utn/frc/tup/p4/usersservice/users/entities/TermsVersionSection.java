package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One role's legal text, in one locale, for one {@link TermsVersion}
 * (DEC-T02/T16). Rows are immutable: editing a DRAFT replaces its rows
 * wholesale (delete then re-insert) rather than updating them in place, so
 * this is a plain entity with no audit history of its own - the parent
 * {@code terms_versions_audit} row already records that the version changed.
 */
// create() documents one @param per factory argument, exceeding PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "terms_version_sections")
public class TermsVersionSection {

    /** Surrogate primary key. */
    @Id
    @Column(name = "id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** The version this section belongs to. */
    @Column(name = "terms_version_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID termsVersionId;

    /** The role this text is shown to. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** BCP-47-ish locale tag, e.g. {@code es} or {@code en}. */
    @Column(name = "locale")
    private String locale;

    /** The legal text itself, as Markdown. */
    @Column(name = "content")
    private String content;

    /** Instant this row was written. */
    @Column(name = "created_at")
    private Instant createdAt;

    /**
     * JPA only: rows are created through {@link #create}.
     */
    protected TermsVersionSection() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates a new section row.
     *
     * @param termsVersionId the version this section belongs to
     * @param role the role this text is shown to
     * @param locale the locale this text is written in
     * @param content the legal text, as Markdown
     * @return the new row, not yet persisted
     */
    public static TermsVersionSection create(UUID termsVersionId, Role role, String locale, String content) {
        TermsVersionSection s = new TermsVersionSection();
        s.id = UUID.randomUUID();
        s.termsVersionId = termsVersionId;
        s.role = role;
        s.locale = locale;
        s.content = content;
        s.createdAt = Instant.now();
        return s;
    }

    /** @return the surrogate primary key */
    public UUID getId() {
        return id;
    }

    /** @return the version this section belongs to */
    public UUID getTermsVersionId() {
        return termsVersionId;
    }

    /** @return the role this text is shown to */
    public Role getRole() {
        return role;
    }

    /** @return the locale this text is written in */
    public String getLocale() {
        return locale;
    }

    /** @return the legal text, as Markdown */
    public String getContent() {
        return content;
    }

    /** @return when this row was written */
    public Instant getCreatedAt() {
        return createdAt;
    }
}

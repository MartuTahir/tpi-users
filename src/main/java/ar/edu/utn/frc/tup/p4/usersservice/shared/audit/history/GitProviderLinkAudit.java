package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Snapshot of a {@code user_git_provider_links} row taken right before one of
 * its updates. Read-only: the audit listener writes these rows, the
 * application never does.
 */
@Entity
@Immutable
@Table(name = "user_git_provider_links_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class GitProviderLinkAudit extends AuditRecord {

    /** Organization scope at the time of the snapshot, or null for platform. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** User that owns the link. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** External Git provider. */
    @Enumerated(EnumType.STRING)
    @Column(name = "provider")
    private GitProvider provider;

    /** Id of the account on the provider. */
    @Column(name = "external_user_id")
    private String externalUserId;

    /** Username on the provider. */
    @Column(name = "username")
    private String username;

    /** Bitbucket author email copied by the audit listener. Null for GitHub. */
    @Column(name = "author_email")
    private String authorEmail;

    /** Instant the link was logically deleted, if it was. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected GitProviderLinkAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the user that owns the link.
     *
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /** Returns the organization scope at the time of the snapshot. */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the external Git provider.
     *
     * @return the provider
     */
    public GitProvider getProvider() {
        return provider;
    }

    /**
     * Returns the id of the account on the provider.
     *
     * @return the provider-side account id
     */
    public String getExternalUserId() {
        return externalUserId;
    }

    /**
     * Returns the username on the provider.
     *
     * @return the provider username
     */
    public String getUsername() {
        return username;
    }

    /**
     * Returns the author email stored on the link at the time of the snapshot.
     *
     * @return the email, or null when the provider does not use one
     */
    public String getAuthorEmail() {
        return authorEmail;
    }

    /**
     * Returns when the link was logically deleted.
     *
     * @return the deletion instant, or {@code null} when the link was active
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }
}

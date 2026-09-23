package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Link between a platform user and an external Git provider account.
 */
@Entity
@Table(name = "user_git_provider_links")
@AuditedTable
public class GitProviderLink extends BaseSoftDeletableEntity {

    /** Max length of the provider enum column. */
    private static final int PROVIDER_COLUMN_LENGTH = 20;

    /** Max length of external user id and username columns. */
    private static final int EXTERNAL_ID_COLUMN_LENGTH = 100;

    /** Owning platform user id. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)", nullable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Git provider of the linked account. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = PROVIDER_COLUMN_LENGTH)
    private GitProvider provider;

    /** Stable provider-side id. DEC-GL-01: never the username. */
    @Column(name = "external_user_id", nullable = false, length = EXTERNAL_ID_COLUMN_LENGTH)
    private String externalUserId;

    /** Display cache only. DEC-GL-01. */
    @Column(nullable = false, length = EXTERNAL_ID_COLUMN_LENGTH)
    private String username;

    /**
     * JPA only: entities are created through {@link #create}.
     */
    protected GitProviderLink() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates a Git provider link for the user.
     * @param userId platform user id
     * @param provider Git provider
     * @param externalUserId stable provider-side id
     * @param username display username cache
     * @return the new link
     */
    public static GitProviderLink create(UUID userId, GitProvider provider,
                                         String externalUserId, String username) {
        GitProviderLink link = new GitProviderLink();
        Instant now = Instant.now();
        link.setId(UUID.randomUUID());
        link.userId = userId;
        link.provider = provider;
        link.externalUserId = externalUserId;
        link.username = username;
        link.setCreatedAt(now);
        link.setUpdatedAt(now);
        return link;
    }

    /**
     * Soft-deletes this link, keeping the row for the audit trail.
     * Subclasses that override must still set both deleted and updated timestamps.
     */
    public void softDelete() {
        setDeletedAt(Instant.now());
        setUpdatedAt(Instant.now());
    }

    /**
     * Returns the owning platform user id.
     *
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /**
     * Returns the Git provider of the linked account.
     *
     * @return the provider
     */
    public GitProvider getProvider() {
        return provider;
    }

    /**
     * Returns the stable provider-side user id.
     *
     * @return the external user id
     */
    public String getExternalUserId() {
        return externalUserId;
    }

    /**
     * Returns the cached display username.
     *
     * @return the username
     */
    public String getUsername() {
        return username;
    }
}

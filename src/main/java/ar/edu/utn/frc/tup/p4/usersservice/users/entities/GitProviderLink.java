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
@SuppressWarnings("PMD.CommentSize") // Factory tags document the organization-scoped link contract.
public class GitProviderLink extends BaseSoftDeletableEntity {

    /** Max length of the provider enum column. */
    private static final int PROVIDER_COLUMN_LENGTH = 20;

    /** Max length of external user id and username columns. */
    private static final int EXTERNAL_ID_COLUMN_LENGTH = 100;

    /** Max length of a mailbox (DEC-BB-13). */
    private static final int AUTHOR_EMAIL_COLUMN_LENGTH = 254;

    /** Owning platform user id. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)", nullable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Organization of the owning account, or null for a platform account. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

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
 * Confirmed provider e-mail, used as the commit author and, for a student
 * GitHub link, as proof that the account belongs to the platform account
 * (DEC-54). Never returned by the link API.
 */
    @Column(name = "author_email", length = AUTHOR_EMAIL_COLUMN_LENGTH)
    private String authorEmail;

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
        return create(userId, provider, externalUserId, username, null);
    }

    /**
 * @param userId platform user id
 * @param provider Git provider
 * @param externalUserId stable provider-side id
 * @param username display username cache
 * @param authorEmail confirmed email, or null for GitHub
 * @return the new link
 */
    public static GitProviderLink create(UUID userId, GitProvider provider,
                                         String externalUserId, String username,
                                         String authorEmail) {
        return createForOrganization(null, userId, provider, externalUserId, username, authorEmail);
    }

    /**
     * Creates an external link scoped to its account organization.
     * @param organizationId the organization identifier, or null for platform scope.
     * @param userId the linked account identifier.
     * @param provider the external identity provider.
     * @param externalUserId the stable provider-side account identifier.
     * @param username the provider username cached for display.
     * @param authorEmail confirmed provider email, or null when unavailable.
     * @return the new provider link.
 */
    public static GitProviderLink createForOrganization(UUID organizationId, UUID userId, GitProvider provider,
                                                         String externalUserId, String username,
                                                         String authorEmail) {
        GitProviderLink link = new GitProviderLink();
        Instant now = Instant.now();
        link.setId(UUID.randomUUID());
        link.userId = userId;
        link.organizationId = organizationId;
        link.provider = provider;
        link.externalUserId = externalUserId;
        link.username = username;
        link.authorEmail = authorEmail;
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
 * Returns the owning organization, or null for a platform account.
 * @return the owning organization identifier, or null for a platform account
 */
    public UUID getOrganizationId() {
        return organizationId;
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
 * Whether a display name fits the username column.
 *
 * @param username display name from the provider
 * @return true when it is short enough to store
 */
    public static boolean usernameFits(String username) {
        return username != null && username.length() <= EXTERNAL_ID_COLUMN_LENGTH;
    }

    /**
 * Returns the cached display username.
 *
 * @return the username
 */
    public String getUsername() {
        return username;
    }

    /**
 * Returns the confirmed Bitbucket email stored as the commit author.
 *
 * @return the author email, or null for a GitHub link
 */
    public String getAuthorEmail() {
        return authorEmail;
    }
}

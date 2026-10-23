package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The permissions one organization gives a SYSTEM pack instead of the factory ones.
 * The system pack row is untouched; only holders of that organization see the override.
 */
// Field documentation is one line each; PMD's cap counts the whole class.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "organization_pack_overrides")
public class OrganizationPackOverride {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Longest permission code. */
    private static final int CODE_LENGTH = 120;

    /** Identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization that owns the override. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** System pack it replaces. */
    @Column(name = "pack_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID packId;

    /** Who changed it last. */
    @Column(name = "updated_by_user_id", columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID updatedByUserId;

    /** Creation instant. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Last change instant. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Permissions the organization gives the pack. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "organization_pack_override_items", joinColumns = @JoinColumn(name = "override_id"))
    @Column(name = "permission_code", nullable = false, length = CODE_LENGTH)
    private Set<String> permissions = new HashSet<>();

    /** Constructor for JPA. */
    protected OrganizationPackOverride() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates an override.
     *
     * @param organizationId the organization that owns it
     * @param packId the SYSTEM pack it replaces
     * @param permissions the permissions the organization gives the pack
     * @param actorId who created it
     * @param now creation instant
     * @return the new override
     */
    public static OrganizationPackOverride of(UUID organizationId, UUID packId, Set<String> permissions,
                                              UUID actorId, Instant now) {
        OrganizationPackOverride override = new OrganizationPackOverride();
        override.id = UUID.randomUUID();
        override.organizationId = Objects.requireNonNull(organizationId, "organizationId is required");
        override.packId = Objects.requireNonNull(packId, "packId is required");
        override.permissions = new HashSet<>(permissions);
        override.updatedByUserId = actorId;
        override.createdAt = Objects.requireNonNull(now, "now is required");
        override.updatedAt = now;
        return override;
    }

    /**
     * Replaces the permissions of this override.
     *
     * @param codes the new permissions
     * @param actorId who changed them
     * @param now change instant
     */
    public void replacePermissions(Set<String> codes, UUID actorId, Instant now) {
        this.permissions.clear();
        this.permissions.addAll(codes);
        this.updatedByUserId = actorId;
        this.updatedAt = now;
    }

    /**
     * Returns the identifier.
     *
     * @return the identifier
     */
    public UUID getId() {
        return id;
    }

    /**
     * Returns the organization.
     *
     * @return the organization
     */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the system pack.
     *
     * @return the system pack
     */
    public UUID getPackId() {
        return packId;
    }

    /**
     * Returns the permissions.
     *
     * @return a copy of the permissions
     */
    public Set<String> getPermissions() {
        return Set.copyOf(permissions);
    }
}

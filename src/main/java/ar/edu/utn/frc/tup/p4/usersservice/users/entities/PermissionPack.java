package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccountKind;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * A named set of permissions. A SYSTEM pack is one row shared by every
 * organization; a CUSTOM pack belongs to an organization or the platform.
 */
// Field documentation is one line each; PMD's cap counts the whole class.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "permission_packs")
public class PermissionPack {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Longest kind name. */
    private static final int KIND_LENGTH = 10;

    /** Longest holder kind name. */
    private static final int HOLDER_LENGTH = 12;

    /** Longest permission code. */
    private static final int CODE_LENGTH = 120;

    /** Longest pack key. */
    private static final int KEY_LENGTH = 60;

    /** Longest pack name. */
    private static final int NAME_LENGTH = 120;

    /** Longest pack description. */
    private static final int DESCRIPTION_LENGTH = 500;

    /** Longest role label stored as a default. */
    private static final int DEFAULT_ROLE_LENGTH = 32;

    /** Whether a pack is shared by all organizations or belongs to one. */
    public enum Kind {

        /** One row for the whole platform, managed by the platform. */
        SYSTEM,

        /** Built by an organization or platform, only valid in its holder scope. */
        CUSTOM
    }

    /** Pack identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Owning organization; null for shared system and platform packs. */
    @Column(name = "organization_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Short unique key inside its organization (or among system packs). */
    @Column(name = "pack_key", nullable = false, updatable = false, length = KEY_LENGTH)
    private String key;

    /** Display name. */
    @Column(name = "name", nullable = false, length = NAME_LENGTH)
    private String name;

    /** Optional description. */
    @Column(name = "description", length = DESCRIPTION_LENGTH)
    private String description;

    /** System or custom. */
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = KIND_LENGTH)
    private Kind kind;

    /** Kind of account that may hold the pack. */
    @Enumerated(EnumType.STRING)
    @Column(name = "holder_kind", nullable = false, updatable = false, length = HOLDER_LENGTH)
    private AccountKind holderKind;

    /** Role that receives this pack for new accounts, or null when it is not a default. */
    @Column(name = "default_for_role", length = DEFAULT_ROLE_LENGTH)
    private String defaultForRole;

    /** Pack this one was copied from, if any. */
    @Column(name = "copied_from_pack_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID copiedFromPackId;

    /** Account that created the pack; null for a seeded system pack. */
    @Column(name = "created_by_user_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID createdByUserId;

    /** Creation instant. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Last change instant. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Deletion instant; a deleted pack is never listed or assigned. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** Permission codes of the pack. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "permission_pack_items", joinColumns = @JoinColumn(name = "pack_id"))
    @Column(name = "permission_code", nullable = false, length = CODE_LENGTH)
    private Set<String> permissions = new HashSet<>();

    /** Required by JPA. */
    protected PermissionPack() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates a system pack, shared by all organizations.
     *
     * @param key unique key among system packs
     * @param name display name
     * @param holderKind kind of account that may hold it
     * @param permissions its permission codes
     * @param now creation instant
     * @return a new, unpersisted pack
     */
    public static PermissionPack system(String key, String name, AccountKind holderKind, Set<String> permissions,
                                        Instant now) {
        PermissionPack pack = base(key, name, holderKind, permissions, now);
        pack.kind = Kind.SYSTEM;
        return pack;
    }

    /**
     * Creates a custom pack of one organization.
     *
     * @param organizationId owning organization
     * @param key unique key inside the organization
     * @param name display name
     * @param permissions its permission codes
     * @param createdByUserId account that builds it
     * @param copiedFromPackId pack it is copied from, or null
     * @param now creation instant
     * @return a new, unpersisted pack
     */
    public static PermissionPack custom(UUID organizationId, String key, String name, Set<String> permissions,
                                        UUID createdByUserId, UUID copiedFromPackId, Instant now) {
        PermissionPack pack = base(key, name, AccountKind.ORGANIZATION, permissions, now);
        pack.kind = Kind.CUSTOM;
        pack.organizationId = Objects.requireNonNull(organizationId, "organizationId is required");
        pack.createdByUserId = createdByUserId;
        pack.copiedFromPackId = copiedFromPackId;
        return pack;
    }

    /**
     * Creates a custom platform pack.
     *
     * @param key unique platform key
     * @param name display name
     * @param permissions its permission codes
     * @param createdByUserId account that created it
     * @param now creation instant
     * @return a new, unpersisted pack
     */
    public static PermissionPack customPlatform(String key, String name, Set<String> permissions,
                                                 UUID createdByUserId, Instant now) {
        PermissionPack pack = base(key, name, AccountKind.PLATFORM, permissions, now);
        pack.kind = Kind.CUSTOM;
        pack.createdByUserId = createdByUserId;
        return pack;
    }

    private static PermissionPack base(String key, String name, AccountKind holderKind, Set<String> permissions,
                                       Instant now) {
        PermissionPack pack = new PermissionPack();
        pack.id = UUID.randomUUID();
        pack.key = Objects.requireNonNull(key, "key is required");
        pack.name = requireText(name, NAME_LENGTH, "name");
        pack.holderKind = Objects.requireNonNull(holderKind, "holderKind is required");
        pack.permissions = new HashSet<>(permissions);
        pack.createdAt = Objects.requireNonNull(now, "now is required");
        pack.updatedAt = now;
        return pack;
    }

    private static String requireText(String value, int max, String field) {
        if (value == null || value.isBlank() || value.trim().length() > max) {
            throw new IllegalArgumentException("A pack " + field + " is required and at most " + max + " long.");
        }
        return value.trim();
    }

    /**
     * Renames the pack and changes its description.
     *
     * @param newName display name
     * @param newDescription description, or null
     * @param now change instant
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void describe(String newName, String newDescription, Instant now) {
        this.name = requireText(newName, NAME_LENGTH, "name");
        this.description = newDescription == null || newDescription.isBlank() ? null
                : requireText(newDescription, DESCRIPTION_LENGTH, "description");
        this.updatedAt = now;
    }

    /**
     * Sets or clears the role for which this pack is the default.
     *
     * @param role role label, or null to clear the default
     * @param now change instant
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void setDefaultForRole(String role, Instant now) {
        this.defaultForRole = role;
        this.updatedAt = now;
    }

    /**
     * Replaces the permissions of the pack.
     *
     * @param codes the new permission codes
     * @param now change instant
     */
    public void replacePermissions(Set<String> codes, Instant now) {
        this.permissions.clear();
        this.permissions.addAll(codes);
        this.updatedAt = now;
    }

    /**
     * Marks the pack as deleted.
     *
     * @param now deletion instant
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void delete(Instant now) {
        this.defaultForRole = null;
        this.deletedAt = now;
        this.updatedAt = now;
    }

    /**
     * Returns the identifier.
     *
     * @return the pack id
     */
    public UUID getId() {
        return id;
    }

    /**
     * Returns the owning organization.
     *
     * @return the organization id, null for a system or platform pack
     */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the key.
     *
     * @return the pack key
     */
    public String getKey() {
        return key;
    }

    /**
     * Returns the display name.
     *
     * @return the name
     */
    public String getName() {
        return name;
    }

    /**
     * Returns the description.
     *
     * @return the description, possibly null
     */
    public String getDescription() {
        return description;
    }

    /**
     * Tells whether the pack is system or custom.
     *
     * @return the kind
     */
    public Kind getKind() {
        return kind;
    }

    /**
     * Returns the kind of account that may hold the pack.
     *
     * @return the holder kind
     */
    public AccountKind getHolderKind() {
        return holderKind;
    }

    /**
     * Returns the role for which the pack is the default.
     *
     * @return role label, or null when the pack is not a default
     */
    public String getDefaultForRole() {
        return defaultForRole;
    }

    /**
     * Returns the pack this one was copied from.
     *
     * @return the source pack id, possibly null
     */
    public UUID getCopiedFromPackId() {
        return copiedFromPackId;
    }

    /**
     * Returns the permissions.
     *
     * @return an unmodifiable copy of the codes
     */
    public Set<String> getPermissions() {
        return Set.copyOf(permissions);
    }

    /**
     * Tells whether the pack was deleted.
     *
     * @return {@code true} once deleted
     */
    public boolean isDeleted() {
        return deletedAt != null;
    }
}

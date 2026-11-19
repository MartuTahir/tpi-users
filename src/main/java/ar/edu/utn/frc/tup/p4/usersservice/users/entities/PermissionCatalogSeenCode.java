package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** A (system pack, permission) pair the startup reconciliation has already seeded or found. */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "permission_catalog_seen_codes")
@IdClass(PermissionCatalogSeenCode.Key.class)
public class PermissionCatalogSeenCode {

    /** Longest pack key. */
    private static final int KEY_LENGTH = 60;

    /** Longest permission code. */
    private static final int CODE_LENGTH = 120;

    /** Key of the system pack. */
    @Id
    @Column(name = "pack_key", nullable = false, updatable = false, length = KEY_LENGTH)
    private String packKey;

    /** The permission. */
    @Id
    @Column(name = "permission_code", nullable = false, updatable = false, length = CODE_LENGTH)
    private String permissionCode;

    /** When the pair was first seen. */
    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    /** Required by JPA. */
    protected PermissionCatalogSeenCode() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Records a pair as seen.
     *
     * @param packKey key of the system pack
     * @param permissionCode the permission
     * @param now when it was first seen
     * @return a new, unpersisted record
     */
    public static PermissionCatalogSeenCode of(String packKey, String permissionCode, Instant now) {
        PermissionCatalogSeenCode seen = new PermissionCatalogSeenCode();
        seen.packKey = Objects.requireNonNull(packKey, "packKey is required");
        seen.permissionCode = Objects.requireNonNull(permissionCode, "permissionCode is required");
        seen.firstSeenAt = Objects.requireNonNull(now, "now is required");
        return seen;
    }

    /**
     * Returns the permission.
     *
     * @return the permission code
     */
    public String getPermissionCode() {
        return permissionCode;
    }

    /**
     * Identity of a seen pair.
     *
     * @param packKey key of the system pack
     * @param permissionCode the permission
     */
    public record Key(String packKey, String permissionCode) implements Serializable {
    }
}

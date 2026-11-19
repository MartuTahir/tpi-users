package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A permission added to, or denied to, one account. A denial always wins. */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "user_permission_grants")
@IdClass(UserPermissionGrant.Key.class)
public class UserPermissionGrant {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Longest permission code. */
    private static final int CODE_LENGTH = 120;

    /** Longest effect name. */
    private static final int EFFECT_LENGTH = 5;

    /** Account concerned. */
    @Id
    @Column(name = "user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Permission code. */
    @Id
    @Column(name = "permission_code", nullable = false, updatable = false, length = CODE_LENGTH)
    private String permissionCode;

    /** Added or denied. */
    @Enumerated(EnumType.STRING)
    @Column(name = "effect", nullable = false, length = EFFECT_LENGTH)
    private Effect effect;

    /** Account that made the change, or null when the system did. */
    @Column(name = "created_by_user_id", columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID createdByUserId;

    /** Instant of the last change. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected UserPermissionGrant() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates a grant.
     *
     * @param userId the account
     * @param permissionCode the permission
     * @param effect added or denied
     * @param createdByUserId who makes the change, or null for the system
     * @param now change instant
     * @return a new, unpersisted grant
     */
    public static UserPermissionGrant of(UUID userId, String permissionCode, Effect effect, UUID createdByUserId,
                                         Instant now) {
        UserPermissionGrant grant = new UserPermissionGrant();
        grant.userId = Objects.requireNonNull(userId, "userId is required");
        grant.permissionCode = Objects.requireNonNull(permissionCode, "permissionCode is required");
        grant.change(effect, createdByUserId, now);
        return grant;
    }

    /**
     * Changes what the row does to the permission.
     *
     * @param newEffect added or denied
     * @param by who makes the change
     * @param now change instant
     */
    public void change(Effect newEffect, UUID by, Instant now) {
        this.effect = Objects.requireNonNull(newEffect, "effect is required");
        this.createdByUserId = by;
        this.createdAt = Objects.requireNonNull(now, "now is required");
    }

    /**
     * Returns who made the latest change.
     *
     * @return the account that set the current effect, or null for the system
     */
    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    /**
     * Returns the account.
     *
     * @return the account id
     */
    public UUID getUserId() {
        return userId;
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
     * Returns what the row does.
     *
     * @return added or denied
     */
    public Effect getEffect() {
        return effect;
    }

    /** What the row does to the permission. */
    public enum Effect {

        /** The permission is added to the account. */
        ALLOW,

        /** The permission is taken away from the account whatever else gives it. */
        DENY
    }

    /**
     * Identity of a grant.
     *
     * @param userId the account
     * @param permissionCode the permission
     */
    public record Key(UUID userId, String permissionCode) implements Serializable {
    }
}

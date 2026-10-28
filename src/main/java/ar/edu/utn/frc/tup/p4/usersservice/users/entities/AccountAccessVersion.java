package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The version of an account's effective permissions: it advances when they change. */
@Entity
@Table(name = "account_access_versions")
public class AccountAccessVersion {

    /** Account concerned. */
    @Id
    @Column(name = "user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Current version, never negative. */
    @Column(name = "version", nullable = false)
    private long version;

    /** Instant of the last advance. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected AccountAccessVersion() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Starts the version of an account at zero.
     *
     * @param userId the account
     * @param now creation instant
     * @return a new, unpersisted version
     */
    public static AccountAccessVersion start(UUID userId, Instant now) {
        AccountAccessVersion access = new AccountAccessVersion();
        access.userId = Objects.requireNonNull(userId, "userId is required");
        access.updatedAt = Objects.requireNonNull(now, "now is required");
        return access;
    }

    /**
     * Advances the version by one.
     *
     * @param now advance instant
     */
    public void advance(Instant now) {
        this.version++;
        this.updatedAt = now;
    }

    /**
     * Returns the version.
     *
     * @return the current version
     */
    public long getVersion() {
        return version;
    }
}

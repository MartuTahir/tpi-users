package ar.edu.utn.frc.tup.p4.usersservice.auth.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One single-use recovery code, kept as a keyed hash. A code leaves the pool
 * when it is consumed or retired; the row is never deleted.
 */
@Entity
@Table(name = "user_recovery_code")
public class UserRecoveryCode extends BaseAuditableEntity {

    /** The user the code belongs to. */
    @Column(name = "user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Hex HMAC-SHA256 of the normalised code. */
    @Column(name = "code_hash", nullable = false, updatable = false, columnDefinition = "CHAR(64)")
    private String codeHash;

    /** When the code was consumed or retired, or {@code null} while usable. */
    @Column(name = "used_at")
    private Instant usedAt;

    /** Required by JPA. */
    protected UserRecoveryCode() {
        // Hibernate instantiates the entity through this.
    }

    /**
     * Creates a usable recovery code.
     *
     * @param userId the user the code belongs to
     * @param codeHash the hex HMAC of the normalised code
     * @param now the instant of creation, from the caller's clock
     * @return a new, unsaved recovery code
     */
    public static UserRecoveryCode create(UUID userId, String codeHash, Instant now) {
        UserRecoveryCode code = new UserRecoveryCode();
        code.setId(UUID.randomUUID());
        code.setCreatedAt(now);
        code.setUpdatedAt(now);
        code.userId = userId;
        code.codeHash = codeHash;
        return code;
    }

    /**
     * Returns the user the code belongs to.
     *
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /**
     * Returns the stored hash.
     *
     * @return the hex HMAC
     */
    public String getCodeHash() {
        return codeHash;
    }

    /**
     * Returns when the code left the pool.
     *
     * @return the instant, or {@code null} while the code is usable
     */
    public Instant getUsedAt() {
        return usedAt;
    }
}

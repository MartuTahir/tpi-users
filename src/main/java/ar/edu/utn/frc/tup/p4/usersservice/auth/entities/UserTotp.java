package ar.edu.utn.frc.tup.p4.usersservice.auth.entities;

import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * A user's TOTP enrolment: the encrypted secret and where it stands. Not an
 * {@code @AuditedTable}, so the ciphertext is never copied to a history table.
 * A disabled row stays; only one row per user can be non-disabled.
 */
@Entity
@Table(name = "user_totp")
// Only the columns that changed are written. last_used_step is advanced by its
// own UPDATE, and a full-row write from a stale entity would undo it.
@DynamicUpdate
public class UserTotp extends BaseAuditableEntity {

    /** Length of the status column. */
    private static final int STATUS_LENGTH = 16;

    /** Where an enrolment stands. */
    public enum Status {
        /** The secret was issued but no code has proven it yet. */
        PENDING,
        /** A code proved the secret; login asks for it. */
        ACTIVE
    }

    /** The user the secret belongs to. */
    @Column(name = "user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** The secret, encrypted, authentication tag included. */
    @Column(name = "secret_ciphertext", nullable = false)
    private byte[] secretCiphertext;

    /** The nonce of that encryption. */
    @Column(name = "nonce", nullable = false)
    private byte[] nonce;

    /** Version of the key that encrypted the secret. */
    @Column(name = "key_version", nullable = false)
    private int keyVersion;

    /** Whether the enrolment is proven yet. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = STATUS_LENGTH)
    private Status status;

    /** Number of the last 30 s step a code was accepted for. */
    @Column(name = "last_used_step", nullable = false)
    private long lastUsedStep;

    /** When a code first proved the secret, or {@code null}. */
    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    /** When the enrolment was disabled, or {@code null} while it stands. */
    @Column(name = "disabled_at")
    private Instant disabledAt;

    /** Required by JPA. */
    protected UserTotp() {
        // Hibernate instantiates the entity through this.
    }

    /**
     * Starts an enrolment that no code has proven yet.
     *
     * @param userId the user the secret belongs to
     * @param sealed the encrypted secret
     * @param now the instant of creation, from the caller's clock
     * @return a new, unsaved enrolment in {@link Status#PENDING}
     */
    public static UserTotp pending(UUID userId, SecretCipher.Sealed sealed, Instant now) {
        UserTotp totp = new UserTotp();
        totp.setId(UUID.randomUUID());
        totp.setCreatedAt(now);
        totp.setUpdatedAt(now);
        totp.userId = userId;
        totp.status = Status.PENDING;
        totp.store(sealed);
        return totp;
    }

    /**
     * Replaces the secret of a pending enrolment, as a repeated setup does.
     * The step counter starts over with the new secret.
     *
     * @param sealed the new encrypted secret
     * @param now the instant of the change, from the caller's clock
     */
    public void replaceSecret(SecretCipher.Sealed sealed, Instant now) {
        store(sealed);
        this.lastUsedStep = 0;
        setUpdatedAt(now);
    }

    /**
     * Marks the enrolment as proven.
     *
     * @param when the instant of the confirmation
     */
    public void activate(Instant when) {
        this.status = Status.ACTIVE;
        this.confirmedAt = when;
        setUpdatedAt(when);
    }

    /**
     * Disables the enrolment. The row stays; it just stops counting.
     *
     * @param when the instant of the deactivation
     */
    public void disable(Instant when) {
        this.disabledAt = when;
        setUpdatedAt(when);
    }

    /**
     * Returns the user the secret belongs to.
     *
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /**
     * Returns the stored secret with what is needed to decrypt it.
     *
     * @return a copy of the ciphertext, nonce and key version
     */
    public SecretCipher.Sealed sealed() {
        return new SecretCipher.Sealed(secretCiphertext.clone(), nonce.clone(), keyVersion);
    }

    /**
     * Returns where the enrolment stands.
     *
     * @return the status
     */
    public Status getStatus() {
        return status;
    }

    /**
     * Returns the last step a code was accepted for.
     *
     * @return the step number, 0 when none was
     */
    public long getLastUsedStep() {
        return lastUsedStep;
    }

    /**
     * Returns when a code first proved the secret.
     *
     * @return the instant, or {@code null}
     */
    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    /**
     * Returns when the enrolment was disabled.
     *
     * @return the instant, or {@code null} while it stands
     */
    public Instant getDisabledAt() {
        return disabledAt;
    }

    private void store(SecretCipher.Sealed sealed) {
        this.secretCiphertext = sealed.ciphertext().clone();
        this.nonce = sealed.nonce().clone();
        this.keyVersion = sealed.keyVersion();
    }
}

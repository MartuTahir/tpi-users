package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A pack given to an account. */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "user_pack_assignments")
@IdClass(UserPackAssignment.Key.class)
public class UserPackAssignment {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Account holding the pack. */
    @Id
    @Column(name = "user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Pack held. */
    @Id
    @Column(name = "pack_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID packId;

    /** Account that made the assignment, or null when the system did. */
    @Column(name = "assigned_by_user_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID assignedByUserId;

    /** Assignment instant. */
    @Column(name = "assigned_at", nullable = false, updatable = false)
    private Instant assignedAt;

    /** Required by JPA. */
    protected UserPackAssignment() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates an assignment.
     *
     * @param userId the account that receives the pack
     * @param packId the pack
     * @param assignedByUserId who assigns it, or null for the system
     * @param now assignment instant
     * @return a new, unpersisted assignment
     */
    public static UserPackAssignment of(UUID userId, UUID packId, UUID assignedByUserId, Instant now) {
        UserPackAssignment assignment = new UserPackAssignment();
        assignment.userId = Objects.requireNonNull(userId, "userId is required");
        assignment.packId = Objects.requireNonNull(packId, "packId is required");
        assignment.assignedByUserId = assignedByUserId;
        assignment.assignedAt = Objects.requireNonNull(now, "now is required");
        return assignment;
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
     * Returns the pack.
     *
     * @return the pack id
     */
    public UUID getPackId() {
        return packId;
    }

    /**
     * Identity of an assignment.
     *
     * @param userId the account
     * @param packId the pack
     */
    public record Key(UUID userId, UUID packId) implements Serializable {
    }
}

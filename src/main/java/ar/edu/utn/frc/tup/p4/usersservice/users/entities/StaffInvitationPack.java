package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** A pack chosen when a platform account was invited, applied once the invitee registers. */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "staff_invitation_packs")
@IdClass(StaffInvitationPack.Key.class)
public class StaffInvitationPack {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Invitation that carries the pack. */
    @Id
    @Column(name = "invitation_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID invitationId;

    /** Pack to give the invitee. */
    @Id
    @Column(name = "pack_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID packId;

    /** Required by JPA. */
    protected StaffInvitationPack() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates the link between an invitation and a pack.
     *
     * @param invitationId the invitation
     * @param packId the pack
     * @return a new, unpersisted link
     */
    public static StaffInvitationPack of(UUID invitationId, UUID packId) {
        StaffInvitationPack link = new StaffInvitationPack();
        link.invitationId = Objects.requireNonNull(invitationId, "invitationId is required");
        link.packId = Objects.requireNonNull(packId, "packId is required");
        return link;
    }

    /**
     * Returns the invitation.
     *
     * @return the invitation id
     */
    public UUID getInvitationId() {
        return invitationId;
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
     * Identity of a link.
     *
     * @param invitationId the invitation
     * @param packId the pack
     */
    public record Key(UUID invitationId, UUID packId) implements Serializable {
    }
}

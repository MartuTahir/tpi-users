package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import java.util.Objects;

/**
 * Classification of one roster e-mail: a {@code kind} and, only for
 * {@link InvitationKind#SKIPPED}, the reason.
 *
 * @param kind   how the e-mail will be handled
 * @param reason why it was skipped, or {@code null} when it was not
 */
public record InvitationClassification(InvitationKind kind, InvitationSkipReason reason) {

    /**
     * Validates that a skipped entry has a reason and that a non-skipped one
     * does not, so the two shapes never drift.
     */
    public InvitationClassification {
        Objects.requireNonNull(kind, "kind is required");
        if (kind == InvitationKind.SKIPPED) {
            Objects.requireNonNull(reason, "a skipped entry requires a reason");
        } else if (reason != null) {
            throw new IllegalArgumentException("only a skipped entry carries a reason");
        }
    }

    /**
     * @param kind the classification kind
     * @return the classification of an entry that will be invited
     */
    public static InvitationClassification of(InvitationKind kind) {
        return new InvitationClassification(kind, null);
    }

    /**
     * @param reason why the entry is skipped
     * @return the classification of an entry that will not be invited
     */
    public static InvitationClassification skipped(InvitationSkipReason reason) {
        return new InvitationClassification(InvitationKind.SKIPPED, reason);
    }

    /**
     * @return whether no invitation is sent for this entry
     */
    public boolean isSkipped() {
        return kind == InvitationKind.SKIPPED;
    }
}

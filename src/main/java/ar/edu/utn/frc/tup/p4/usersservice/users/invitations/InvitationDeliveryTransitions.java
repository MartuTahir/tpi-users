package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * The only place that decides how a delivery result moves an invitation. E5
 * records arrive late, twice and out of order, and the same link can gather a
 * {@code SENT} and then a {@code BOUNCED}, so every rule is monotone: a status
 * moves forward and never back, and a result that does not apply changes
 * nothing. The table mirrors the Cursos consumer ({@code InvitationTransitions})
 * so both services tell the same story.
 */
@SuppressWarnings("PMD.CommentSize") // One @param per argument exceeds the cap.
public final class InvitationDeliveryTransitions {

    /** Statuses a first {@code SENT} can reach: only a queued mail. */
    private static final Set<InvitationDeliveryStatus> AWAITING_DELIVERY =
            EnumSet.of(InvitationDeliveryStatus.QUEUED);

    /** Statuses a provider failure can still reach. */
    private static final Set<InvitationDeliveryStatus> MAY_FAIL =
            EnumSet.of(InvitationDeliveryStatus.QUEUED, InvitationDeliveryStatus.SENT);

    /** Statuses a bounce can still reach, even after the relay accepted the mail. */
    private static final Set<InvitationDeliveryStatus> MAY_BOUNCE = EnumSet.of(
            InvitationDeliveryStatus.QUEUED, InvitationDeliveryStatus.SENT,
            InvitationDeliveryStatus.FAILED);

    /** Provider reasons are stored for support, never parsed: bound their size. */
    private static final int MAX_REASON_LENGTH = 200;

    private InvitationDeliveryTransitions() {
    }

    /**
     * Applies one result to a token state.
     *
     * @param state current token state
     * @param status reported status, one of {@code SENT}, {@code FAILED} or {@code BOUNCED}
     * @param occurredAt moment the provider reported it, or null to use now
     * @param reason provider reason, nullable
     * @return the updated state, or empty when the result must be discarded
     */
    public static Optional<InvitationTokenState> apply(InvitationTokenState state,
                                                       InvitationDeliveryStatus status,
                                                       Instant occurredAt, String reason) {
        Instant when = occurredAt != null ? occurredAt : Instant.now();
        if (!isMonotoneInTime(state, when) || !isAllowed(state.deliveryStatus(), status)) {
            return Optional.empty();
        }
        return Optional.of(state.withDelivery(status, when, truncate(reason)));
    }

    /**
     * A report older than the last applied one belongs to an earlier moment and
     * must not rewind the state, even when the transition itself would be legal.
     *
     * @param state current token state
     * @param when moment of the incoming result
     * @return whether the incoming result is not older than the stored one
     */
    private static boolean isMonotoneInTime(InvitationTokenState state, Instant when) {
        return state.deliveryUpdatedAt() == null || !when.isBefore(state.deliveryUpdatedAt());
    }

    /**
     * @param current status stored on the token
     * @param next status reported by Notifications
     * @return whether the transition moves the state forward
     */
    private static boolean isAllowed(InvitationDeliveryStatus current, InvitationDeliveryStatus next) {
        return switch (next) {
            case SENT -> AWAITING_DELIVERY.contains(current);
            case FAILED -> MAY_FAIL.contains(current);
            case BOUNCED -> MAY_BOUNCE.contains(current);
            case QUEUED -> false;
        };
    }

    /**
     * @param reason provider reason, nullable
     * @return the reason capped at {@value #MAX_REASON_LENGTH} characters
     */
    private static String truncate(String reason) {
        if (reason == null || reason.length() <= MAX_REASON_LENGTH) {
            return reason;
        }
        return reason.substring(0, MAX_REASON_LENGTH);
    }
}

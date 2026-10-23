package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/**
 * The delivery state could not be written because the link kept changing under
 * the compare-and-set. Retryable, not poison: the claim rolls back and Kafka
 * redelivers the same result, which is applied on the next attempt. If every
 * retry loses, the record ends in {@code notifications.events.DLT} and has to
 * be republished.
 */
public class InvitationDeliveryContendedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the mail event id the contention was about
     */
    public InvitationDeliveryContendedException(String message) {
        super(message);
    }
}

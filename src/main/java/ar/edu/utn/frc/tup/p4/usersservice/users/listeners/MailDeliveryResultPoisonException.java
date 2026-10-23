package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

/**
 * A delivery-result record that cannot be applied and must not be retried.
 * The listener error handler dead-letters it at once.
 */
public class MailDeliveryResultPoisonException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message why the record is poison
     */
    public MailDeliveryResultPoisonException(String message) {
        super(message);
    }
}

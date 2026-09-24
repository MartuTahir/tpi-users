package ar.edu.utn.frc.tup.p4.usersservice.users;

/**
 * Thrown when a domain invariant on {@code User} is violated, regardless of
 * the caller: HTTP request, provider callback, or a future non-HTTP job.
 */
public class InvalidUserDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception describing the rejected value.
     *
     * @param message why the value is rejected
     */
    public InvalidUserDataException(String message) {
        super(message);
    }
}

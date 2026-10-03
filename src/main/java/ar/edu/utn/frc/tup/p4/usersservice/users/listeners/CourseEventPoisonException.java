package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

/**
 * A course-validation record that cannot be applied and must not be retried.
 * The listener error handler dead-letters it at once.
 */
public class CourseEventPoisonException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message why the record is poison
     */
    public CourseEventPoisonException(String message) {
        super(message);
    }

    /**
     * @param message why the record is poison
     * @param cause the failure that made the record unreadable
     */
    public CourseEventPoisonException(String message, Throwable cause) {
        super(message, cause);
    }
}

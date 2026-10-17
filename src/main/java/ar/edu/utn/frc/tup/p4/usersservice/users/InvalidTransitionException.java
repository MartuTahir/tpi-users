package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;

/**
 * Thrown when an account status transition is not allowed.
 */
public class InvalidTransitionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The status the account had. */
    private final AccountStatus fromStatus;

    /** The status that was requested. */
    private final AccountStatus toStatus;

    /**
     * Creates the exception describing the rejected transition.
     *
     * @param from the current account status
     * @param to   the requested account status
     */
    public InvalidTransitionException(AccountStatus from, AccountStatus to) {
        super("Invalid transition: " + from + " -> " + to);
        this.fromStatus = from;
        this.toStatus = to;
    }

    /** @return the status the account had */
    public final AccountStatus getFromStatus() {
        return fromStatus;
    }

    /** @return the status that was requested */
    public final AccountStatus getToStatus() {
        return toStatus;
    }
}

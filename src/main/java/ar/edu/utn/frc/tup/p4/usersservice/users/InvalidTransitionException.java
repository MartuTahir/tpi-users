package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;

/**
 * Thrown when an account status transition is not allowed.
 */
public class InvalidTransitionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception describing the rejected transition.
     *
     * @param from the current account status
     * @param to   the requested account status
     */
    public InvalidTransitionException(AccountStatus from, AccountStatus to) {
        super("Invalid transition: " + from + " -> " + to);
    }
}

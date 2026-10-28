package ar.edu.utn.frc.tup.p4.authz;

/** Deliberately carries no upstream body, URL, token or underlying exception. */
public final class UsersUnavailableException extends RuntimeException {
    public UsersUnavailableException() { super("Permission source unavailable"); }
}

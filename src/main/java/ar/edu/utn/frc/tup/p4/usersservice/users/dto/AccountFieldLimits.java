package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Longest values the {@code users} columns accept (V1__users.sql). Without them
 * a long value reaches the database and comes back as a duplicate e-mail conflict.
 */
public final class AccountFieldLimits {

    /** Longest first names or last names, in characters. */
    public static final int MAX_NAMES = 100;

    /** Longest student number, in characters. */
    public static final int MAX_LEGAJO = 20;

    /** Longest account e-mail, in characters. */
    public static final int MAX_EMAIL = 255;

    /** Private constructor for utility class. */
    private AccountFieldLimits() {
        // Utility class.
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * How the second factor of a login is answered.
 */
public enum SecondFactorMethod {
    /** A code sent to the user's mailbox. */
    EMAIL,
    /** A code from the user's authenticator app, or a recovery code. */
    TOTP
}

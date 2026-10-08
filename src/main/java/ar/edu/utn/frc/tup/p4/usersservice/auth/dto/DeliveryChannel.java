package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * Mailbox that received the latest login code for a challenge.
 */
public enum DeliveryChannel {
    /** The account's institutional address. */
    INSTITUTIONAL,
    /** The verified backup address. */
    SECONDARY
}

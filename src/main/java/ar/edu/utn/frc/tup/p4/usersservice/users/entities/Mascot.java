package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

/**
 * Mascots an organization can show. The UI kit names each drawing
 * with the same string, so a new one is added here with its name.
 * Names are stored as text (32 characters at most), never renamed.
 */
public enum Mascot {
    /** The robot. */
    ROBOT,
    /** A developer with a hoodie and headphones. */
    DEV,
    /** A book. */
    BOOK,
    /** A graduation cap. */
    GRAD,
    /** A laptop. */
    LAPTOP,
    /** A terminal window. */
    TERMINAL,
    /** A pencil. */
    PENCIL,
    /** A coffee mug. */
    MUG,
    /** The Docker whale. */
    DOCKER,
    /** A database. */
    DATABASE,
    /** No mascot. */
    NONE
}

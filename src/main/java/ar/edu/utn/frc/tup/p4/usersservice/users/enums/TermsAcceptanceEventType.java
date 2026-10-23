package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/**
 * One entry of the {@code TermsAcceptance} event log (DEC-T13). The log is
 * append-only: a new acceptance after a revocation is a new row, never an
 * update of the old one.
 */
@SuppressWarnings("PMD.CommentSize")
public enum TermsAcceptanceEventType {
    /** The user accepted a terms version (gate, notice or re-acceptance). */
    ACCEPTED,
    /** The user voluntarily withdrew their acceptance (DEC-T10). */
    REVOKED,
    /** The launch the user had accepted early was cancelled: that acceptance no longer counts. */
    CANCELLED
}

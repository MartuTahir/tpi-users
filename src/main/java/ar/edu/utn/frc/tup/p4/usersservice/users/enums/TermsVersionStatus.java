package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/**
 * Lifecycle of a {@code TermsVersion} (DEC-T01/T05/T14).
 * {@code DRAFT -> SCHEDULED -> ACTIVE -> RETIRED}; nothing ever leaves this
 * set backwards except {@code SCHEDULED -> DRAFT} (cancelling a schedule).
 */
public enum TermsVersionStatus {
    /** Being edited by an ADMIN; not scheduled, never shown to anyone else. */
    DRAFT,
    /** Has an {@code effectiveFrom}; the activation job promotes it on that date. */
    SCHEDULED,
    /** The current version; at most one at a time (DB-enforced). */
    ACTIVE,
    /** A former ACTIVE version. Never deleted (DEC-T14): the public history. */
    RETIRED
}

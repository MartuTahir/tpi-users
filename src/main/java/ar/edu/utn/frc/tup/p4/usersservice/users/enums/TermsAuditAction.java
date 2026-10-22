package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/**
 * What a row of the terms audit log says happened. Versions are handled by admins (or by the
 * activation job); acceptances are the people's own.
 */
@SuppressWarnings("PMD.CommentSize")
public enum TermsAuditAction {
    /** An admin created a draft. */
    VERSION_DRAFT_CREATED,
    /** An admin changed the content of a draft. */
    VERSION_DRAFT_EDITED,
    /** An admin deleted a draft. */
    VERSION_DRAFT_DELETED,
    /** An admin scheduled a draft, giving it its code and dates. */
    VERSION_SCHEDULED,
    /** An admin cancelled a scheduled launch. */
    VERSION_SCHEDULE_CANCELLED,
    /** The activation job made a scheduled version the one in force. */
    VERSION_ACTIVATED,
    /** The activation job retired the version a newer one replaced. */
    VERSION_RETIRED,
    /** A person accepted the version in force (at the gate, at sign-up or from the profile). */
    ACCEPTED,
    /** A person accepted a scheduled version before it took effect. */
    ACCEPTED_EARLY,
    /** A person withdrew their acceptance of the version in force. */
    REVOKED,
    /** A person withdrew an early acceptance of a still-scheduled version. */
    EARLY_ACCEPTANCE_WITHDRAWN,
    /** An early acceptance lost its effect because the launch was cancelled. */
    EARLY_ACCEPTANCE_VOIDED,
    /** A person declined the terms at the gate. */
    REJECTED
}

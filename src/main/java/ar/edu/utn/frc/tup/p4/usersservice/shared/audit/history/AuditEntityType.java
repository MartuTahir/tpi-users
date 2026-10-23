package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

/**
 * Kind of audited entity a history entry belongs to; one value per
 * {@code *_audit} table.
 */
public enum AuditEntityType {

    /** A row of {@code users}. */
    USER,

    /** A row of {@code email_whitelist}. */
    WHITELIST_ENTRY,

    /** A row of {@code whitelist_requests}. */
    WHITELIST_REQUEST,

    /** A row of {@code service_clients}. */
    SERVICE_CLIENT,

    /** A row of {@code user_git_provider_links}. */
    GIT_PROVIDER_LINK,

    /** The single row of {@code platform_settings}. */
    PLATFORM_SETTINGS,

    /** The single row of {@code legal_settings}. */
    LEGAL_SETTINGS,

    /** A row of {@code staff_invitations}. */
    STAFF_INVITATION
}

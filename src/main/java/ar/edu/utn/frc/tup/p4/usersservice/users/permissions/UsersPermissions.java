package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

/**
 * The permission codes this service declares and enforces. Each one stands
 * for what a role could do on an endpoint before roles became labels.
 */
public final class UsersPermissions {

    /** List and manage every account of the organization. */
    public static final String USERS_READ = "users.users.read";

    /** Look up staff and read public profiles, without account administration. */
    public static final String DIRECTORY_READ = "users.directory.read";

    /** Read name, email and student number of a student of a cohort the caller teaches. */
    public static final String COHORT_STUDENT_PROFILE_READ = "users.cohort-student-profile.read";

    /** Deactivate people. */
    public static final String USERS_WRITE = "users.users.write";

    /** Create people. */
    public static final String USERS_CREATE = "users.users.create";

    /** Change someone's role label. */
    public static final String ROLES_WRITE = "users.roles.write";

    /** Read the whitelist. */
    public static final String WHITELIST_READ = "users.whitelist.read";

    /** Add to and remove from the whitelist. */
    public static final String WHITELIST_WRITE = "users.whitelist.write";

    /** Ask for someone to be whitelisted. */
    public static final String WHITELIST_REQUESTS_WRITE = "users.whitelist-requests.write";

    /** Read whitelist requests. */
    public static final String WHITELIST_REQUESTS_READ = "users.whitelist-requests.read";

    /** Approve or reject whitelist requests. */
    public static final String WHITELIST_REQUESTS_RESOLVE = "users.whitelist-requests.resolve";

    /** Revoke and resend staff invitations. */
    public static final String STAFF_INVITATIONS_WRITE = "users.staff-invitations.write";

    /** Revoke invitations. */
    public static final String INVITATIONS_WRITE = "users.invitations.write";

    /** Read another person's access history. */
    public static final String ACCESS_HISTORY_READ = "users.access-history.read";

    /** Read the audit trail. */
    public static final String AUDIT_READ = "users.audit.read";

    /** Read the aggregate user statistics of the own organization. */
    public static final String STATS_READ = "users.stats.read";

    /** Read the settings of the own organization. */
    public static final String ORGANIZATION_READ = "users.organization.read";

    /** Edit the settings of the own organization. */
    public static final String ORGANIZATION_WRITE = "users.organization.write";

    /** See packs. */
    public static final String PACK_READ = "users.pack.read";

    /** Build and edit the packs of the organization. */
    public static final String PACK_WRITE = "users.pack.write";

    /** See the packs, extras and denials of a person. */
    public static final String ACCESS_READ = "users.access.read";

    /** Assign packs and add or remove extras and denials. */
    public static final String ACCESS_WRITE = "users.access.write";

    /** See the packs and denials of a platform account (platform). */
    public static final String PLATFORM_ACCESS_READ = "platform.access.read";

    /** Assign packs and add or remove permissions of a platform account (platform). */
    public static final String PLATFORM_ACCESS_WRITE = "platform.access.write";

    /** Build and edit custom permission packs for the platform. */
    public static final String PLATFORM_PACK_WRITE = "platform.pack.write";

    /** List platform accounts. */
    public static final String PLATFORM_ACCOUNT_READ = "platform.account.read";

    /** Create, suspend and reactivate platform accounts. */
    public static final String PLATFORM_ACCOUNT_WRITE = "platform.account.write";

    /** Create organizations (platform). */
    public static final String PLATFORM_ORGANIZATION_WRITE = "platform.organization.write";

    /** Read organizations (platform). */
    public static final String PLATFORM_ORGANIZATION_READ = "platform.organization.read";

    /** Suspend and reactivate organizations (platform). */
    public static final String PLATFORM_ORGANIZATION_SUSPEND = "platform.organization.suspend";

    /** Create and revoke support grants (platform). */
    public static final String PLATFORM_SUPPORT_WRITE = "platform.support.write";

    /** Ask for temporary support access to an organization (platform). */
    public static final String PLATFORM_SUPPORT_ACCESS = "platform.support.access";

    /** Read the aggregate user statistics of every organization (platform). */
    public static final String PLATFORM_USER_STATS_READ = "platform.user-stats.read";

    /** Add and remove permissions on the platform-wide base packs (platform). */
    public static final String PLATFORM_BASE_PACKS_WRITE = "platform.base-packs.write";

    /** View the data-rights requests of the organization. */
    public static final String DATA_REQUESTS_READ = "users.data-requests.read";

    /** Verify, decide and ask for information on data-rights requests. */
    public static final String DATA_REQUESTS_RESOLVE = "users.data-requests.resolve";

    /** Execute approved data-rights requests. */
    public static final String DATA_REQUESTS_EXECUTE = "users.data-requests.execute";

    /** Reveal the sealed identity of an anonymized account. */
    public static final String SEALED_IDENTITY_REVEAL = "users.sealed-identity.reveal";

    /** Create, approve, cancel and execute erasure batches and inactivity warnings. */
    public static final String DATA_BATCH_EXECUTE = "users.data-batch.execute";

    /** Place and release retention holds. */
    public static final String RETENTION_HOLDS_WRITE = "users.retention-holds.write";

    /** File a data-rights request on behalf of another person. */
    public static final String DATA_REQUESTS_CREATE = "users.data-requests.create";

    /** Log a request received in writing, without being able to resolve it. */
    public static final String DATA_REQUESTS_INTAKE = "users.data-requests.intake";

    /** View the retention terms of the organization. */
    public static final String RETENTION_READ = "users.retention.read";

    /** Edit retention templates and the business calendar of the organization. */
    public static final String RETENTION_WRITE = "users.retention.write";

    /** Read the privacy audit of the organization. */
    public static final String PRIVACY_AUDIT_READ = "users.privacy-audit.read";

    /** Edit the privacy profile of the organization. */
    public static final String PRIVACY_PROFILE_WRITE = "users.privacy-profile.write";

    /** View the data-rights requests of the platform (platform). */
    public static final String PLATFORM_DATA_REQUESTS_READ = "platform.data-requests.read";

    /** Execute approved data-rights requests of the platform (platform). */
    public static final String PLATFORM_DATA_REQUESTS_EXECUTE = "platform.data-requests.execute";

    /** Resolve data-rights requests of the platform (platform). */
    public static final String PLATFORM_DATA_REQUESTS_RESOLVE = "platform.data-requests.resolve";

    /** View the retention terms of the platform (platform). */
    public static final String PLATFORM_RETENTION_READ = "platform.retention.read";

    /** Edit platform retention terms, floors, calendar and profile (platform). */
    public static final String PLATFORM_RETENTION_WRITE = "platform.retention.write";

    /** Re-apply the erasures of the ledger after a restore (platform). */
    public static final String PLATFORM_PRIVACY_RESTORES_EXECUTE = "platform.privacy-restores.execute";

    /** Change the services the orchestrator waits for (platform). */
    public static final String PLATFORM_PRIVACY_SERVICES_WRITE = "platform.privacy-services.write";

    /** Read the privacy audit of the platform (platform). */
    public static final String PLATFORM_PRIVACY_AUDIT_READ = "platform.privacy-audit.read";

    private UsersPermissions() { }
}

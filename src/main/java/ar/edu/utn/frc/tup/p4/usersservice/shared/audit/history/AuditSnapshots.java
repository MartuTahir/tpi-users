package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The columns each kind of entity shows in the audit log, once for its history
 * rows and once for its current row. Both lists of a kind must name the same
 * columns in the same order, so an entry reads the same whichever table it came
 * from; a test pins that. Keys are HTTP wire names, hence snake_case.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.ClassNamingConventions"})
public final class AuditSnapshots {

    /** Snapshot key of the logical-deletion instant. */
    private static final String DELETED_AT = "deleted_at";

    /** Snapshot key of an entity's organization identifier. */
    private static final String ORGANIZATION_ID = "organization_id";

    /** Snapshot key of an email address. */
    private static final String EMAIL = "email";

    /** Snapshot key of a role. */
    private static final String ROLE = "role";

    /** Columns of {@code users} history rows. */
    public static final Columns<UserAudit> USER_HISTORY = new Columns<UserAudit>()
            .with(ORGANIZATION_ID, UserAudit::getOrganizationId)
            .with("first_names", UserAudit::getFirstNames)
            .with("last_names", UserAudit::getLastNames)
            .with("legajo", UserAudit::getLegajo)
            .with(EMAIL, UserAudit::getEmail)
            .with("secondary_email", UserAudit::getSecondaryEmail)
            .with("secondary_email_verified", UserAudit::isSecondaryEmailVerified)
            .with("google_email", UserAudit::getGoogleEmail)
            .with(ROLE, UserAudit::getRole)
            .with("account_status", UserAudit::getAccountStatus)
            .with("email_verified", UserAudit::isEmailVerified)
            .with("must_change_password", UserAudit::isMustChangePassword)
            .with("password_changed_at", UserAudit::getPasswordChangedAt)
            .with("github_username", UserAudit::getGithubUsername)
            .with(DELETED_AT, UserAudit::getDeletedAt);

    /** Columns of the current {@code users} row. */
    public static final Columns<User> USER_CURRENT = new Columns<User>()
            .with(ORGANIZATION_ID, User::getOrganizationId)
            .with("first_names", User::getFirstNames)
            .with("last_names", User::getLastNames)
            .with("legajo", User::getLegajo)
            .with(EMAIL, User::getEmail)
            .with("secondary_email", User::getSecondaryEmail)
            .with("secondary_email_verified", User::isSecondaryEmailVerified)
            .with("google_email", User::getGoogleEmail)
            .with(ROLE, User::getRole)
            .with("account_status", User::getAccountStatus)
            .with("email_verified", User::isEmailVerified)
            .with("must_change_password", User::mustChangePassword)
            .with("password_changed_at", User::getPasswordChangedAt)
            .with("github_username", User::getGithubUsername)
            .with(DELETED_AT, User::getDeletedAt);

    /** Columns of {@code email_whitelist} history rows. */
    public static final Columns<EmailWhitelistAudit> WHITELIST_ENTRY_HISTORY =
            new Columns<EmailWhitelistAudit>()
                    .with(ORGANIZATION_ID, EmailWhitelistAudit::getOrganizationId)
                    .with(EMAIL, EmailWhitelistAudit::getEmail)
                    .with(ROLE, EmailWhitelistAudit::getRole)
                    .with("added_by", EmailWhitelistAudit::getAddedBy)
                    .with(DELETED_AT, EmailWhitelistAudit::getDeletedAt);

    /** Columns of the current {@code email_whitelist} row. */
    public static final Columns<EmailWhitelist> WHITELIST_ENTRY_CURRENT = new Columns<EmailWhitelist>()
            .with(ORGANIZATION_ID, EmailWhitelist::getOrganizationId)
            .with(EMAIL, EmailWhitelist::getEmail)
            .with(ROLE, EmailWhitelist::getRole)
            .with("added_by", EmailWhitelist::getAddedBy)
            .with(DELETED_AT, EmailWhitelist::getDeletedAt);

    /** Columns of {@code whitelist_requests} history rows. */
    public static final Columns<WhitelistRequestAudit> WHITELIST_REQUEST_HISTORY =
            new Columns<WhitelistRequestAudit>()
                    .with(ORGANIZATION_ID, WhitelistRequestAudit::getOrganizationId)
                    .with("requested_email", WhitelistRequestAudit::getRequestedEmail)
                    .with("requested_by", WhitelistRequestAudit::getRequestedBy)
                    .with("reason", WhitelistRequestAudit::getReason)
                    .with("status", WhitelistRequestAudit::getStatus)
                    .with("resolved_by", WhitelistRequestAudit::getResolvedBy)
                    .with("rejection_reason", WhitelistRequestAudit::getRejectionReason)
                    .with("resolved_at", WhitelistRequestAudit::getResolvedAt);

    /** Columns of the current {@code whitelist_requests} row. */
    public static final Columns<WhitelistRequest> WHITELIST_REQUEST_CURRENT =
            new Columns<WhitelistRequest>()
                    .with(ORGANIZATION_ID, WhitelistRequest::getOrganizationId)
                    .with("requested_email", WhitelistRequest::getRequestedEmail)
                    .with("requested_by", WhitelistRequest::getRequestedBy)
                    .with("reason", WhitelistRequest::getReason)
                    .with("status", WhitelistRequest::getStatus)
                    .with("resolved_by", WhitelistRequest::getResolvedBy)
                    .with("rejection_reason", WhitelistRequest::getRejectionReason)
                    .with("resolved_at", WhitelistRequest::getResolvedAt);

    /** Columns of {@code service_clients} history rows. */
    public static final Columns<ServiceClientAudit> SERVICE_CLIENT_HISTORY =
            new Columns<ServiceClientAudit>()
                    .with("client_id", ServiceClientAudit::getClientId)
                    .with("description", ServiceClientAudit::getDescription)
                    .with(DELETED_AT, ServiceClientAudit::getDeletedAt);

    /** Columns of the current {@code service_clients} row. */
    public static final Columns<ServiceClient> SERVICE_CLIENT_CURRENT = new Columns<ServiceClient>()
            .with("client_id", ServiceClient::getClientId)
            .with("description", ServiceClient::getDescription)
            .with(DELETED_AT, ServiceClient::getDeletedAt);

    /** Columns of {@code user_git_provider_links} history rows. */
    public static final Columns<GitProviderLinkAudit> GIT_PROVIDER_LINK_HISTORY =
            new Columns<GitProviderLinkAudit>()
                    .with(ORGANIZATION_ID, GitProviderLinkAudit::getOrganizationId)
                    .with("user_id", GitProviderLinkAudit::getUserId)
                    .with("provider", GitProviderLinkAudit::getProvider)
                    .with("external_user_id", GitProviderLinkAudit::getExternalUserId)
                    .with("username", GitProviderLinkAudit::getUsername)
                    .with(DELETED_AT, GitProviderLinkAudit::getDeletedAt);

    /** Columns of the current {@code user_git_provider_links} row. */
    public static final Columns<GitProviderLink> GIT_PROVIDER_LINK_CURRENT =
            new Columns<GitProviderLink>()
                    .with(ORGANIZATION_ID, GitProviderLink::getOrganizationId)
                    .with("user_id", GitProviderLink::getUserId)
                    .with("provider", GitProviderLink::getProvider)
                    .with("external_user_id", GitProviderLink::getExternalUserId)
                    .with("username", GitProviderLink::getUsername)
                    .with(DELETED_AT, GitProviderLink::getDeletedAt);

    /** Columns of {@code platform_settings} history rows. */
    public static final Columns<PlatformSettingsAudit> PLATFORM_SETTINGS_HISTORY =
            new Columns<PlatformSettingsAudit>()
                    .with("git_link_required", PlatformSettingsAudit::isGitLinkRequired);

    /** Columns of the current {@code platform_settings} row. */
    public static final Columns<PlatformSettings> PLATFORM_SETTINGS_CURRENT =
            new Columns<PlatformSettings>()
                    .with("git_link_required", PlatformSettings::isGitLinkRequired);

    /** Columns of {@code legal_settings} history rows. */
    public static final Columns<LegalSettingsAudit> LEGAL_SETTINGS_HISTORY =
            new Columns<LegalSettingsAudit>()
                    .with("min_days_between_versions", LegalSettingsAudit::getMinDaysBetweenVersions)
                    .with("fallback_locale", LegalSettingsAudit::getFallbackLocale);

    /** Columns of the current {@code legal_settings} row. */
    public static final Columns<LegalSettings> LEGAL_SETTINGS_CURRENT = new Columns<LegalSettings>()
            .with("min_days_between_versions", LegalSettings::getMinDaysBetweenVersions)
            .with("fallback_locale", LegalSettings::getFallbackLocale);

    /** Columns of {@code staff_invitations} history rows; never the token hash. */
    public static final Columns<StaffInvitationAudit> STAFF_INVITATION_HISTORY =
            new Columns<StaffInvitationAudit>()
                    .with(ORGANIZATION_ID, StaffInvitationAudit::getOrganizationId)
                    .with("whitelist_entry_id", StaffInvitationAudit::getWhitelistEntryId)
                    .with(EMAIL, StaffInvitationAudit::getEmail)
                    .with(ROLE, StaffInvitationAudit::getRole)
                    .with("inviter_id", StaffInvitationAudit::getInviterId)
                    .with("state", StaffInvitationAudit::getState)
                    .with("generation", StaffInvitationAudit::getGeneration)
                    .with("expires_at", StaffInvitationAudit::getExpiresAt)
                    .with("accepted_at", StaffInvitationAudit::getAcceptedAt)
                    .with("revoked_at", StaffInvitationAudit::getRevokedAt);

    /** Columns of the current {@code staff_invitations} row; never the token hash. */
    public static final Columns<StaffInvitation> STAFF_INVITATION_CURRENT =
            new Columns<StaffInvitation>()
                    .with(ORGANIZATION_ID, StaffInvitation::getOrganizationId)
                    .with("whitelist_entry_id", StaffInvitation::getWhitelistEntryId)
                    .with(EMAIL, StaffInvitation::getEmail)
                    .with(ROLE, StaffInvitation::getRole)
                    .with("inviter_id", StaffInvitation::getInviterId)
                    .with("state", StaffInvitation::getState)
                    .with("generation", StaffInvitation::getGeneration)
                    .with("expires_at", StaffInvitation::getExpiresAt)
                    .with("accepted_at", StaffInvitation::getAcceptedAt)
                    .with("revoked_at", StaffInvitation::getRevokedAt);

    private AuditSnapshots() {
        // Constants only.
    }

    /**
     * An ordered list of snapshot columns, each with the getter that reads it.
     *
     * @param <T> the row type the getters read
     */
    public static final class Columns<T> {

        /** Getter of each column, in the order the snapshot shows them. */
        private final Map<String, Function<T, Object>> getters = new LinkedHashMap<>();

        /**
         * Adds a column.
         *
         * @param name the snapshot key
         * @param getter reads the column from a row
         * @return this list, to chain
         */
        public Columns<T> with(String name, Function<T, ?> getter) {
            getters.put(name, getter::apply);
            return this;
        }

        /**
         * Reads every column of a row.
         *
         * @param row the audited row
         * @return the snapshot, in column order
         */
        public Map<String, Object> of(T row) {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            getters.forEach((name, getter) -> snapshot.put(name, getter.apply(row)));
            return snapshot;
        }

        /**
         * Names the columns in the order the snapshot shows them.
         *
         * @return the snapshot keys, in order
         */
        public List<String> names() {
            return List.copyOf(getters.keySet());
        }
    }
}

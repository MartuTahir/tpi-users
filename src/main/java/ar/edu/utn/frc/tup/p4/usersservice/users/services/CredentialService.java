package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * THE DOOR between modules. auth/ consumes it through a direct Java call,
 * NEVER over HTTP: there is no network hop between auth/ and users/.
 * The password hash never leaves this call.
 */
// VerifiedCredentials has 6 components: checkstyle requires one @param per
// component, which unavoidably exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public interface CredentialService {

    /** Public organization context exposed through the auth/users boundary.
 *
 * @param id stable organization identifier
 * @param slug public slug used to select the organization
 */
    record OrganizationContext(UUID id, String slug) { }

    /** Resolves an active organization, hiding unknown and suspended slugs behind one 404.
 *
 * @param slug the organization slug
 * @return the resolved organization context
 */
    OrganizationContext requireActiveOrganization(String slug);

    /**
    /**
     * Locks an eligible emergency-recovery account until the caller commits.
     * @param userId target account
     * @return whether it is an ACTIVE, non-deleted ADMIN
     */
    boolean lockEmergencyAdministrator(UUID userId);

    /**
     * Tells whether an account holds the ADMIN role, whatever its state, without locking it.
     * @param userId target account
     * @return whether the account exists with the ADMIN role
     */
    boolean hasAdministratorRole(UUID userId);

    /**
     * Tells whether a live account is suspended, without locking it.
     * @param userId target account
     * @return whether the account exists, is not deleted and is SUSPENDED
     */
    boolean isSuspended(UUID userId);

    /**
     * Snapshots other ACTIVE, non-deleted administrators for a security alert.
     * @param userId recovered account to exclude
     * @param organizationId organization scope, or null for platform accounts
     * @return recipient identifiers and stored mailboxes
     */
    List<AlertRecipient> emergencyAlertRecipients(UUID userId, UUID organizationId);

    /**
     * Minimal security-alert destination; validation excludes unusable mailboxes.
     * @param userId recipient account
     * @param email stored address, never included in security audit metadata
     */
    record AlertRecipient(UUID userId,
            @NotBlank @Email @Size(max = AlertRecipient.MAX_EMAIL_LENGTH)
            @Pattern(regexp = "[^\\p{Cntrl}]*") String email) {
        /** Maximum usable stored mailbox length for an alert request. */
        private static final int MAX_EMAIL_LENGTH = 254;

        @Override
        public String toString() {
            return "AlertRecipient[userId=" + userId + ", email=REDACTED]";
        }
    }

    /**
     * Result of a successful credential check.
     *
     * @param userId the user id
     * @param roles the user's roles
     * @param accountStatus the account status
     * @param mustChangePassword whether a password change is pending
     * @param email the user's email
     * @param firstNames the user's first names
     * @param organizationId the organization identifier, or null for platform accounts
     */
    record VerifiedCredentials(UUID userId, List<Role> roles, AccountStatus accountStatus,
                               boolean mustChangePassword, String email, String firstNames,
                               UUID organizationId) { }

    /**
 * Checks an email and password pair.
 *
 * @param email the login email
 * @param plainPassword the plain password
 * @param organizationId the organization scope, or null for the platform namespace
 * @return the verified credentials, or {@code null} if the user does not
 *     exist OR the password is wrong - without telling them apart
 */
    VerifiedCredentials verifyCredentials(String email, String plainPassword, UUID organizationId);

    /**
 * DEC-23 - the est/pwd/onb claims come from the row, not from another token.
 * AuthService consumes it when issuing and when refreshing (tasks 13 and 14).
 * @param roles the user's roles
 * @param accountStatus the account status
 * @param mustChangePassword whether a password change is pending
 * @param firstLogin whether onboarding is still pending
 * @param organizationId the organization identifier, or null for platform accounts
 */
    record TokenData(List<Role> roles, AccountStatus accountStatus,
                     boolean mustChangePassword, boolean firstLogin, UUID organizationId) { }

    /**
 * Reads the data that goes into a user's token claims.
 *
 * @param userId the token owner
 * @return the claims data, read from the user row
 */
    TokenData tokenData(UUID userId);

    /**
 * The account a delegated service token is issued for.
 *
 * @param userId the account id
 * @param organizationId the organization the account belongs to, or null for platform accounts
 */
    record ActiveActor(UUID userId, UUID organizationId) { }

    /**
 * Finds the account a delegated service token names, only when it exists and is ACTIVE.
 *
 * @param userId the account id
 * @return the account, or empty when it does not exist or is not active
 */
    Optional<ActiveActor> findActiveActor(UUID userId);

    /**
 * Tells whether the organization a service token asserts exists and is ACTIVE.
 *
 * @param organizationId the organization id
 * @return true only for an existing, active organization
 */
    boolean isOrganizationActive(UUID organizationId);

    /**
     * The maximum of trusted devices set by the user's organization (DEC-56).
     *
     * @param userId the user
     * @return the organization's value; empty for a platform account or an organization without one
     */
    OptionalInt organizationTrustedDevicesLimit(UUID userId);

    /**
 * Tells whether the verified backup address of the account is the address Google is linked with. It
 * happens when Google is linked with an address other than the main one, which then becomes the backup.
 *
 * @param userId the account id
 * @return true when the verified backup address is the linked Google address
 */
    boolean isGoogleBackup(UUID userId);

    /**
 * Data needed to send a password reset email.
 *
 * @param userId the user id
 * @param email the user's email
 * @param firstNames the user's first names
 */
    record ResetData(UUID userId, String email, String firstNames) { }

    /**
 * Looks up a user for a password reset. The constant response is built by
 * PasswordService (task 15).
 *
 * @param email the email the reset was requested for
 * @param organizationId the organization scope, or null for the platform namespace
 * @return the reset data, or {@code null} if it does not exist
 */
    ResetData findForPasswordReset(String email, UUID organizationId);

    /**
 * Backup mailbox of an active account, plus the institutional address
 * needed to send a login code back to it.
 *
 * @param accountEmail the institutional address
 * @param firstNames the greeting name
 * @param email the backup address, or {@code null} when none is stored
 * @param verified whether that address was confirmed
 */
    record BackupMailbox(String accountEmail, String firstNames, String email, boolean verified) { }

    /**
 * Reads the backup mailbox. Does not change credentials.
 *
 * @param userId the account
 * @return the mailbox, empty when the account has no backup address
 */
    BackupMailbox backupMailbox(UUID userId);

    /**
 * The account that has a Google account linked.
 *
 * @param userId the account id
 * @param accountStatus its lifecycle state, so the caller decides if it may sign in
 * @param email the account's institutional email, where the second-factor code goes
 * @param firstNames the account's first names, for that mail
 * @param mustChangePassword whether a forced password change is pending
 */
    record GoogleAccount(UUID userId, AccountStatus accountStatus, String email, String firstNames,
                         boolean mustChangePassword) { }

    /**
 * Finds the active account that has this Google account linked. It looks
 * only at the Google account id, never at an address.
 *
 * @param googleSub Google's stable id for the account
 * @param organizationId the organization scope, or null for the platform namespace
 * @return the account, empty when no active account has it linked
 */
    Optional<GoogleAccount> findByGoogleSub(String googleSub, UUID organizationId);

    /**
 * Makes the stored Google address follow the one Google reports now. When a
 * backup address mirrors it, that moves too and stays verified. Does nothing
 * when the address did not change.
 *
 * @param userId the account the Google account is linked to
 * @param googleSub Google's stable id for the account
 * @param email the address Google reports now, already normalized
 * @throws ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException {@code google-email-unusable}
 *         when the address is institutional or already another account's backup address.
 *         Nothing is changed and the link is kept.
 */
    void followGoogleEmail(UUID userId, String googleSub, String email);

    /**
 * Replaces a user's password.
 *
 * @param userId the user whose password changes
 * @param newPlainPassword the new plain password
 */
    void updatePassword(UUID userId, String newPlainPassword);

    /**
 * Checks a user's current password.
 *
 * @param userId the user to check
 * @param plainPassword the plain password to verify
 * @return {@code true} if the password matches
 */
    boolean verifyPasswordOf(UUID userId, String plainPassword);

    /**
 * HU #4075 - records a successful login: sets the first-access instant
 * once and always moves the last-access instant forward. Called right
 * after the second factor is verified, before tokens are issued.
 *
 * @param userId the user who just completed a login
 */
    void recordLogin(UUID userId);

    /**
 * HU #4068 & #4076 - records the login in the user's access history and, per
 * the policy, queues a new-device/new-place alert. Runs in the caller's
 * transaction: the history row and the alert succeed or fail together.
 *
 * @param userId the user who just completed a login
 * @param client where the request came from; no IP means nothing is recorded
 * @param policy whether to evaluate a new device/place or only record history
 */
    void recordLoginHistory(UUID userId, ClientContext client, LoginAlertPolicy policy);
}

package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditExclude;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidTransitionException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Formula;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.ACTIVE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.DEACTIVATED;
import static ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.PENDING_COURSE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.PENDING_EMAIL;
import static ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.SUSPENDED;

/**
 * Platform user account: identity, credentials and account lifecycle state.
 */
// create/createAdmin need many @param tags; that exceeds PMD CommentSize.
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Entity
@Table(name = "users")
@AuditedTable
public class User extends BaseSoftDeletableEntity {

    /** DEC-21 - DoD criterion #22. */
    private static final Map<AccountStatus, Set<AccountStatus>> VALID_TRANSITIONS = Map.of(
            PENDING_EMAIL, EnumSet.of(ACTIVE, PENDING_COURSE, DEACTIVATED),
            PENDING_COURSE, EnumSet.of(ACTIVE, DEACTIVATED),
            ACTIVE, EnumSet.of(DEACTIVATED, SUSPENDED),
            SUSPENDED, EnumSet.of(ACTIVE, DEACTIVATED),
            DEACTIVATED, EnumSet.noneOf(AccountStatus.class));

    /** GitHub's own username rules: 1-39 chars, alphanumeric or single hyphens, never leading/trailing/doubled. */
    private static final Pattern GITHUB_USERNAME =
            Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}$");

    /** Null only for a platform account. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Changed only by the transactional revocation ledger, never by a stale JPA flush. */
    @Column(name = "auth_epoch", nullable = false, insertable = false, updatable = false)
    private long authEpoch;

    /** Active-email index value, read-only and omitted from audit snapshots. */
    @Formula("active_email")
    @AuditExclude
    private String activeEmail;

    /** Account holder's first names. */
    @Column(name = "first_names")
    private String firstNames;

    /** Account holder's last names. */
    @Column(name = "last_names")
    private String lastNames;

    /** Student/staff file number when applicable. */
    private String legajo;

    /** Account email, stored in lowercase. */
    private String email;

    /** Backup address, stored in lowercase. Null when the account has none. */
    @Column(name = "secondary_email")
    private String secondaryEmail;

    /** Whether the backup address was confirmed from that mailbox. */
    @Column(name = "secondary_email_verified")
    private boolean secondaryEmailVerified;

    /** Google's stable id for the linked account. Null when none is linked. */
    @Column(name = "google_sub")
    private String googleSub;

    /** The address Google reported for the linked account, in lowercase. */
    @Column(name = "google_email")
    private String googleEmail;

    /** BCrypt hash of the account password. */
    @AuditExclude
    @Column(name = "password_hash")
    private String passwordHash;

    /** Role granted to this account. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** Current account lifecycle status. */
    @Enumerated(EnumType.STRING)
    @Column(name = "account_status")
    private AccountStatus accountStatus;

    /** Whether the email address has been verified. */
    @Column(name = "email_verified")
    private boolean emailVerified;

    /** Whether the user must change the password on next login. */
    // PMD AvoidFieldNameMatchingMethodName: JPA name; rename breaks audit keys.
    @Column(name = "must_change_password")
    @SuppressWarnings("PMD.AvoidFieldNameMatchingMethodName")
    private boolean mustChangePassword;

    /** Mirrored GitHub username from a verified provider link. */
    @Column(name = "github_username")
    private String githubUsername;

    /** Avatar reference when set. */
    @Column(name = "avatar_ref")
    private String avatarRef;

    /** Banner reference when set. */
    @Column(name = "banner_ref")
    private String bannerRef;

    /** Whether the account has not completed first-login onboarding yet. */
    @Column(name = "first_login")
    private boolean firstLogin;

    /** Whether the guided tour was completed. */
    @Column(name = "guided_tour_completed")
    private boolean guidedTourCompleted;

    /** Version of the terms accepted at registration, or by a later re-acceptance. */
    @Column(name = "terms_version_accepted")
    private String acceptedTermsVersion;

    /** Instant when the terms were accepted. {@code null} when {@code acceptedTermsVersion} is {@code null}. */
    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

    /**
     * A SCHEDULED version accepted ahead of its effective date (DEC-T01 early
     * accept). Deliberately separate from {@code acceptedTermsVersion}: the
     * TERMS gate only ever compares that one against the ACTIVE version, so
     * recording an early acceptance here never changes what the gate sees
     * until {@link #promotePreAcceptanceIfMatches} actually applies it.
     */
    @Column(name = "pre_accepted_terms_version")
    private String preAcceptedTermsVersion;

    /**
     * Newest terms version this account has been shown a non-blocking notice
     * for (DEC-T15, scenario 4a), so the fallback banner does not reappear on
     * every request once acknowledged. {@code null} means none was ever shown.
     */
    @Column(name = "terms_last_seen_version")
    private String termsLastSeenVersion;

    /**
     * Version whose launch was cancelled after this account was told about it
     * (DEC-T24): set at cancel time only for accounts that dismissed its
     * advance notice ({@link #termsLastSeenVersion}) or pre-accepted it, and
     * cleared once they acknowledge it. {@code null} means no cancellation
     * notice is pending - including for accounts that never heard of the launch.
     */
    @Column(name = "cancelled_terms_notice_version")
    private String cancelledTermsNoticeVersion;

    /** Instant of the last password change; {@code null} if never changed since sign-up. */
    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    /**
     * When the PENDING_COURSE reconciler stopped re-checking this account: its
     * invitation code expired or its attempts ran out. {@code null} means it is
     * still re-checked. STUDENT_ENROLLED activates the account either way.
     */
    @Column(name = "reconcile_given_up_at")
    private Instant reconcileGivenUpAt;

    /**
     * JPA only: entities are created through factory methods.
     */
    protected User() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates a new user in {@code PENDING_EMAIL}.
     * @param firstNames the account holder's first names
     * @param lastNames the account holder's last names
     * @param email the account email
     * @param passwordHash the BCrypt password hash
     * @param role the role granted at creation
     * @param termsVersion the accepted terms version, or {@code null} for the two
     *        infrastructure admin flows that must fall into the gate (DEC-T08):
     *        {@code AdminBootstrap} and {@code AdminRecoveryCommand}
     * @return the new user
     */
    @SuppressWarnings("PMD.NullAssignment")
    public static User create(String firstNames, String lastNames, String email,
                             String passwordHash, Role role, String termsVersion) {
        return createForOrganization(null, firstNames, lastNames, email, passwordHash, role, termsVersion);
    }

    /**
     * Creates an account in the supplied organization; null denotes the platform namespace.
     * @param organizationId the organization identifier, or null for the platform namespace.
     * @param firstNames the account holder's first names.
     * @param lastNames the account holder's last names.
     * @param email the account email address.
     * @param passwordHash the encoded password to store.
     * @param role role assigned to the new account.
     * @param termsVersion the version of the accepted terms.
     * @return the new user.
 */
    // A missing accepted version intentionally records no acceptance instant (DEC-T08).
    @SuppressWarnings("PMD.NullAssignment")
    public static User createForOrganization(UUID organizationId, String firstNames, String lastNames, String email,
                                             String passwordHash, Role role, String termsVersion) {
        User u = new User();
        u.setId(UUID.randomUUID());
        u.organizationId = organizationId;
        u.firstNames = firstNames;
        u.lastNames = lastNames;
        u.email = email.toLowerCase(Locale.ROOT);   // DEC-20 rule 4
        u.passwordHash = passwordHash;
        u.role = role;
        u.accountStatus = PENDING_EMAIL;
        u.firstLogin = true;
        u.acceptedTermsVersion = termsVersion;
        // PMD NullAssignment: intentional - DEC-T08, no version means no
        // acceptance happened, so there is no instant to record.
        u.termsAcceptedAt = termsVersion == null ? null : Instant.now();
        Instant now = Instant.now();
        u.setCreatedAt(now);
        u.setUpdatedAt(now);
        return u;
    }

    /**
 * Creates an ADMIN already in {@code ACTIVE}.
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param passwordHash the BCrypt password hash
 * @param termsVersion the accepted terms version
 * @return the new admin user
 */
    public static User createAdmin(String firstNames, String lastNames, String email,
                                  String passwordHash, String termsVersion) {
        return createAdminForOrganization(null, firstNames, lastNames, email, passwordHash, termsVersion);
    }

    /**
     * Creates an active administrator in the supplied organization.
     * @param organizationId the organization identifier, or null for the platform namespace.
     * @param firstNames the account holder's first names.
     * @param lastNames the account holder's last names.
     * @param email the account email address.
     * @param passwordHash the encoded password to store.
     * @param termsVersion the version of the accepted terms.
     * @return the new admin user.
 */
    public static User createAdminForOrganization(UUID organizationId, String firstNames, String lastNames,
                                                  String email, String passwordHash, String termsVersion) {
        User u = createForOrganization(organizationId, firstNames, lastNames, email,
                passwordHash, Role.ADMIN, termsVersion);
        u.accountStatus = ACTIVE;
        u.emailVerified = true;
        u.mustChangePassword = true;    // RF-USR-01
        return u;
    }

    private void transitionTo(AccountStatus target) {
        if (!VALID_TRANSITIONS.get(this.accountStatus).contains(target)) {
            throw new InvalidTransitionException(this.accountStatus, target);
        }
        this.accountStatus = target;
        setUpdatedAt(Instant.now());
    }

    /**
 * PENDING_EMAIL to ACTIVE (PROFESSOR/ADMIN) or PENDING_COURSE (STUDENT).
 */
    public void activate() {
        transitionTo(role == Role.STUDENT ? PENDING_COURSE : ACTIVE);
        this.emailVerified = true;
    }

    /**
 * PENDING_COURSE to ACTIVE. No-op if already ACTIVE (DEC-13 idempotency).
 * Only a verified STUDENT in PENDING_COURSE may pass, regardless of the
 * caller (Kafka listener, CLI, test, or a future endpoint) - the
 * transitions map alone would also let PENDING_EMAIL through.
 *
 * @return {@code true} if the account moved to ACTIVE, {@code false} if it already was
 */
    public boolean activateAfterCourseValidation() {
        if (this.accountStatus == ACTIVE) {
            return false;
        }
        if (this.role != Role.STUDENT || this.accountStatus != PENDING_COURSE || !this.emailVerified) {
            throw new InvalidTransitionException(this.accountStatus, ACTIVE);
        }
        transitionTo(ACTIVE);
        return true;
    }

    /**
 * Deactivates the account and soft-deletes the row.
 * Subclasses that override must still run the DEACTIVATED transition.
 */
    public void deactivate() {
        transitionTo(DEACTIVATED);
        setDeletedAt(Instant.now());
    }

    /** Temporarily suspends the account without soft-deleting it. */
    public void suspend() {
        transitionTo(SUSPENDED);
    }

    /** Reactivates an account previously suspended by platform administration. */
    public void reactivate() {
        transitionTo(ACTIVE);
    }

    /**
 * DEC-GL-11: marks the guided tour only. Does not clear first_login.
 * Rejects {@code false}: onboarding closes only once the tour is done,
 * for every caller, not just the HTTP DTO's {@code @AssertTrue}.
 *
 * @param tourOk whether the guided tour was completed
 */
    public void completeOnboarding(boolean tourOk) {
        if (!tourOk) {
            throw new InvalidUserDataException("Onboarding cannot close before the guided tour is completed.",
                    UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE);
        }
        this.guidedTourCompleted = true;
        setUpdatedAt(Instant.now());
    }

    /**
 * Resolves onboarding for an account that has none: a platform account has no
 * course terms, profile or guided tour, so it must not wait behind the
 * onboarding gate once its mandatory password change is done.
 */
    public void resolveOnboardingNotApplicable() {
        this.guidedTourCompleted = true;
        this.firstLogin = false;
        setUpdatedAt(Instant.now());
    }

    /** DEC-GL-14: only path that clears first_login (via closeOnboardingIfReady). */
    public void clearFirstLogin() {
        this.firstLogin = false;
        setUpdatedAt(Instant.now());
    }

    /**
 * DEC-GL-11: mirror of the verified provider login. Validated here, not just
 * in a request DTO, because the caller is a provider callback, not a form.
 *
 * @param username the GitHub username to mirror
 */
    public void mirrorGithubUsername(String username) {
        if (!isValidGithubUsername(username)) {
            throw new InvalidUserDataException("Invalid GitHub username.", "github_username",
                    UsersErrorCode.VALIDATION_INVALID_FORMAT);
        }
        this.githubUsername = username;
        setUpdatedAt(Instant.now());
    }

    /**
 * Checks a candidate against GitHub's own username rules, without mutating
 * state. Shared by {@link #mirrorGithubUsername(String)} and callers that
 * must fail before any write, such as {@code GitProviderLinkService}.
 *
 * @param username the candidate to check
 * @return {@code true} when it matches GitHub's username rules
 */
    public static boolean isValidGithubUsername(String username) {
        return username != null && GITHUB_USERNAME.matcher(username).matches();
    }

    /**
 * DEC-GL-13 / DEC-GL-15: unlink clears the mirror so GET /me stays honest.
 */
    @SuppressWarnings("PMD.NullAssignment")
    public void clearGithubUsername() {
        // PMD NullAssignment: intentional - DEC-GL-13/15 unlink clears mirror.
        this.githubUsername = null;
        setUpdatedAt(Instant.now());
    }

    /**
 * Points the profile photo at a new storage object.
 *
 * @param key the object key of the uploaded avatar
 */
    public void changeAvatar(String key) {
        this.avatarRef = key;
        setUpdatedAt(Instant.now());
    }

    /** Removes the profile photo reference. */
    @SuppressWarnings("PMD.NullAssignment")
    public void clearAvatar() {
        // PMD NullAssignment: intentional - no photo means no reference.
        this.avatarRef = null;
        setUpdatedAt(Instant.now());
    }

    /**
 * Points the profile banner at a new storage object.
 *
 * @param key the object key of the uploaded banner
 */
    public void changeBanner(String key) {
        this.bannerRef = key;
        setUpdatedAt(Instant.now());
    }

    /** Removes the profile banner reference. */
    @SuppressWarnings("PMD.NullAssignment")
    public void clearBanner() {
        // PMD NullAssignment: intentional - no banner means no reference.
        this.bannerRef = null;
        setUpdatedAt(Instant.now());
    }

    /**
 * Replaces the password hash, clears the must-change flag and stamps the
 * change. The single entry point for both a user change and a reset.
 * Subclasses that override must clear {@code mustChangePassword}.
 *
 * @param newHash the new BCrypt password hash
 */
    public void changePassword(String newHash) {
        Instant now = Instant.now();
        this.passwordHash = newHash;
        this.mustChangePassword = false;
        this.passwordChangedAt = now;
        setUpdatedAt(now);
    }

    /**
 * Returns when the password was last changed.
 *
 * @return the instant, or {@code null} if it was never changed since sign-up
 */
    public Instant getPasswordChangedAt() {
        return passwordChangedAt;
    }

    /**
     * Stops the roster re-checks for this account. Idempotent: the first
     * instant is kept, so a repeated mark does not rewrite the row.
     *
     * @param when the instant the reconciler gave up
     * @return {@code true} if the account was not marked yet
     */
    public boolean giveUpReconcile(Instant when) {
        if (reconcileGivenUpAt != null) {
            return false;
        }
        this.reconcileGivenUpAt = when;
        return true;
    }

    /**
     * Returns when the reconciler stopped re-checking this account.
     *
     * @return the instant, or {@code null} while it is still re-checked
     */
    public Instant getReconcileGivenUpAt() {
        return reconcileGivenUpAt;
    }

    /**
     * Re-applies the registration data of an account that stopped in
     * {@code PENDING_EMAIL}, when the student comes back through a fresh
     * invitation link. The mailbox is proven by the token, so this update
     * carries the same trust as the original form.
     *
     * @param newFirstNames the account holder's first names
     * @param newLastNames the account holder's last names
     * @param newLegajo the student number
     * @param newPasswordHash the BCrypt hash of the new password
     */
    @SuppressWarnings("PMD.CommentSize") // One @param line per parameter exceeds the cap.
    public void resumeRegistration(String newFirstNames, String newLastNames, String newLegajo,
                                   String newPasswordHash) {
        this.firstNames = newFirstNames;
        this.lastNames = newLastNames;
        this.legajo = newLegajo;
        this.passwordHash = newPasswordHash;
        setUpdatedAt(Instant.now());
    }

    /**
 * Flags the account so the next login requires a password change.
 */
    public void requirePasswordChange() {
        this.mustChangePassword = true;
    }

    /**
 * Changes the account role.
 *
 * @param newRole the role to assign
 */
    public void changeRole(Role newRole) {
        this.role = newRole;
        setUpdatedAt(Instant.now());
    }

    /**
 * Test-only: builds a User in an arbitrary state, bypassing transitions.
 *
 * @param status the account status to force
 */
    public void forceStatusForTest(AccountStatus status) {
        this.accountStatus = status;
    }

    /**
 * Returns the account holder's first names.
 *
 * @return the first names
 */
    public String getFirstNames() {
        return firstNames;
    }

    /**
 * Returns the account holder's last names.
 *
 * @return the last names
 */
    public String getLastNames() {
        return lastNames;
    }

    /**
 * Returns the student/staff file number when set.
 *
 * @return the legajo, or {@code null}
 */
    public String getLegajo() {
        return legajo;
    }

    /**
 * Sets the student/staff file number.
 *
 * @param newLegajo the legajo to store
 */
    public void setLegajo(String newLegajo) {
        this.legajo = newLegajo;
    }

    /**
 * Returns the account email.
 *
 * @return the email in lowercase
 */
    public String getEmail() {
        return email;
    }

    /**
 * Returns the authority snapshot loaded with this account's claims.
 * @return the persisted session epoch
 */
    public long getAuthEpoch() {
        return authEpoch;
    }

    /** @return the organization identifier */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
 * Returns the BCrypt password hash.
 *
 * @return the password hash
 */
    public String getPasswordHash() {
        return passwordHash;
    }

    /**
 * Returns the role granted to this account.
 *
 * @return the role
 */
    public Role getRole() {
        return role;
    }

    /**
 * Returns the current account lifecycle status.
 *
 * @return the account status
 */
    public AccountStatus getAccountStatus() {
        return accountStatus;
    }

    /**
 * Whether the email address has been verified.
 *
 * @return {@code true} when verified
 */
    public boolean isEmailVerified() {
        return emailVerified;
    }

    /**
     * Replaces the backup address and clears its proof. The previous address
     * is released in the same write. While Google is linked the backup address
     * is Google's own, so only that address (or none) may be stored, unless
     * Google is on the main e-mail: then the backup address is independent.
     *
     * @param address the new backup address, already normalized
     * @throws IllegalStateException when Google is linked to a different address
     */
    public void replaceSecondaryEmail(String address) {
        String normalized = address.toLowerCase(Locale.ROOT);
        if (googleSub != null && !normalized.equals(googleEmail) && !isGoogleOnMainEmail()) {
            throw new IllegalStateException("The backup address is Google's while a Google account is linked");
        }
        this.secondaryEmail = normalized;
        this.secondaryEmailVerified = false;
        setUpdatedAt(Instant.now());
    }

    /**
 * Marks the stored backup address as confirmed from that mailbox.
 */
    public void markSecondaryEmailVerified() {
        this.secondaryEmailVerified = true;
        setUpdatedAt(Instant.now());
    }

    /** Removes the backup address and its proof. Null is the stored empty state. */
    @SuppressWarnings("PMD.NullAssignment")
    public void clearSecondaryEmail() {
        this.secondaryEmail = null;
        this.secondaryEmailVerified = false;
        setUpdatedAt(Instant.now());
    }

    /**
 * Returns the backup address.
 *
 * @return the address, or {@code null} when none is stored
 */
    public String getSecondaryEmail() {
        return secondaryEmail;
    }

    /**
 * Whether the backup address was confirmed.
 *
 * @return {@code true} when it was confirmed
 */
    public boolean isSecondaryEmailVerified() {
        return secondaryEmailVerified;
    }

    /**
     * Links a Google account. The address Google reported becomes the verified
     * backup address in the same write, and any other backup address is
     * released: Google already proved the mailbox. When that address is the main
     * e-mail it is not a backup, and the backup address is left as it is.
     *
     * @param subject Google's stable id for the account
     * @param address the address Google reported, already normalized
     */
    public void linkGoogle(String subject, String address) {
        String normalized = address.toLowerCase(Locale.ROOT);
        this.googleSub = subject;
        this.googleEmail = normalized;
        if (!normalized.equalsIgnoreCase(email)) {
            this.secondaryEmail = normalized;
            this.secondaryEmailVerified = true;
        }
        setUpdatedAt(Instant.now());
    }

    /**
     * Whether the linked Google address is the account's main e-mail. Then Google
     * is not the backup address and the backup address does not depend on it.
     *
     * @return {@code true} when Google is linked with the main e-mail
     */
    public boolean isGoogleOnMainEmail() {
        return googleSub != null && googleEmail != null && googleEmail.equalsIgnoreCase(email);
    }

    /**
     * Unlinks the Google account. The backup address and its proof stay as
     * they were: only the way to sign in goes away.
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void unlinkGoogle() {
        this.googleSub = null;
        this.googleEmail = null;
        setUpdatedAt(Instant.now());
    }

    /**
 * Follows a new address reported by the same Google account, moving the
 * backup address with it. Both columns change in one write because the
 * database checks that they match.
 *
 * @param address the new address Google reported, already normalized
 */
    public void moveGoogleEmail(String address) {
        String normalized = address.toLowerCase(Locale.ROOT);
        this.googleEmail = normalized;
        this.secondaryEmail = normalized;
        this.secondaryEmailVerified = true;
        setUpdatedAt(Instant.now());
    }

    /**
 * Follows a new address reported by the same Google account when there is
 * no backup address to move with it.
 *
 * @param address the new address Google reported, already normalized
 * @throws IllegalStateException when a backup address is stored
 */
    public void updateGoogleEmail(String address) {
        if (secondaryEmail != null) {
            throw new IllegalStateException("Use moveGoogleEmail when a backup address is stored");
        }
        this.googleEmail = address.toLowerCase(Locale.ROOT);
        setUpdatedAt(Instant.now());
    }

    /**
 * Returns Google's stable id for the linked account.
 *
 * @return the {@code sub}, or {@code null} when no Google account is linked
 */
    public String getGoogleSub() {
        return googleSub;
    }

    /**
 * Returns the address Google reported for the linked account.
 *
 * @return the address, or {@code null} when no Google account is linked
 */
    public String getGoogleEmail() {
        return googleEmail;
    }

    /**
 * Whether a Google account is linked.
 *
 * @return {@code true} when a Google account is linked
 */
    public boolean isGoogleLinked() {
        return googleSub != null;
    }

    /**
 * Whether the user must change the password on next login.
 *
 * @return {@code true} when a password change is required
 */
    public boolean mustChangePassword() {
        return mustChangePassword;
    }

    /**
 * Returns the mirrored GitHub username when linked.
 *
 * @return the username, or {@code null}
 */
    public String getGithubUsername() {
        return githubUsername;
    }

    /**
 * Returns the avatar reference when set.
 *
 * @return the avatar ref, or {@code null}
 */
    public String getAvatarRef() {
        return avatarRef;
    }

    /**
 * Returns the banner reference when set.
 *
 * @return the banner ref, or {@code null}
 */
    public String getBannerRef() {
        return bannerRef;
    }

    /**
 * Whether first-login onboarding is still pending.
 *
 * @return {@code true} while first login is pending
 */
    public boolean isFirstLogin() {
        return firstLogin;
    }

    /**
 * Whether the guided tour was completed.
 *
 * @return {@code true} when the tour is done
 */
    public boolean isGuidedTourCompleted() {
        return guidedTourCompleted;
    }

    /**
 * Returns when the terms were accepted.
 *
 * @return the acceptance instant
 */
    public Instant getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    /**
 * Returns the accepted terms version.
 *
 * @return the terms version string
 */
    public String getAcceptedTermsVersion() {
        return acceptedTermsVersion;
    }

    /**
     * Records acceptance of a terms version: the gate (first acceptance or
     * re-acceptance after enforcement), or a voluntary re-acceptance from
     * the profile (DEC-T01/T10).
     *
     * @param versionCode the version accepted
     */
    public void acceptTerms(String versionCode) {
        this.acceptedTermsVersion = Objects.requireNonNull(versionCode, "versionCode is required");
        this.termsAcceptedAt = Instant.now();
        setUpdatedAt(Instant.now());
    }

    /**
     * Returns the SCHEDULED version accepted ahead of its effective date, if any.
     *
     * @return the version string, or {@code null} if none is pending
     */
    public String getPreAcceptedTermsVersion() {
        return preAcceptedTermsVersion;
    }

    /**
     * Accepts a version that is still SCHEDULED, ahead of its effective date
     * (DEC-T01): recorded separately so it never substitutes for the real
     * acceptance of the currently ACTIVE version until that version actually
     * goes live - see {@link #promotePreAcceptanceIfMatches}.
     *
     * @param versionCode the SCHEDULED version accepted ahead of time
     */
    public void preAcceptTerms(String versionCode) {
        this.preAcceptedTermsVersion = Objects.requireNonNull(versionCode, "versionCode is required");
        setUpdatedAt(Instant.now());
    }

    /**
     * Called when {@code activatedVersionCode} goes ACTIVE: if it matches this
     * account's pending early acceptance, promotes it into the real one, same
     * as if the account had just accepted it - no further action needed from
     * the user, and the TERMS gate never sees it as unaccepted.
     *
     * @param activatedVersionCode the version that just became ACTIVE
     * @param when the instant of the promotion
     * @return {@code true} if a matching pre-acceptance was consumed
     */
    @SuppressWarnings("PMD.NullAssignment")
    public boolean promotePreAcceptanceIfMatches(String activatedVersionCode, Instant when) {
        if (preAcceptedTermsVersion == null || !preAcceptedTermsVersion.equals(activatedVersionCode)) {
            return false;
        }
        this.acceptedTermsVersion = preAcceptedTermsVersion;
        this.termsAcceptedAt = when;
        // PMD NullAssignment: intentional - the pre-acceptance was just
        // consumed into the real one above, so nothing is pending anymore.
        this.preAcceptedTermsVersion = null;
        setUpdatedAt(when);
        return true;
    }

    /**
     * Withdraws the current acceptance (DEC-T10). The caller is responsible
     * for ending the session immediately, same as the forced rejection path.
     * Also clears any pending pre-acceptance (DEC-T01): otherwise a later
     * promotion would silently restore {@code acceptedTermsVersion} to the
     * version just revoked, undoing an explicit revocation with no new
     * acceptance event.
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void revokeTerms() {
        // PMD NullAssignment: intentional - revoking means no accepted version.
        this.acceptedTermsVersion = null;
        this.termsAcceptedAt = null;
        this.preAcceptedTermsVersion = null;
        setUpdatedAt(Instant.now());
    }

    /**
     * Withdraws an early acceptance of a still-SCHEDULED version (DEC-T01).
     * Unlike {@link #revokeTerms}, this never touches {@code acceptedTermsVersion}
     * and never needs to end the session: the gate only ever reads the real
     * acceptance, which this never affected in the first place.
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void withdrawPreAcceptance() {
        // PMD NullAssignment: intentional - withdrawing means nothing is pending.
        this.preAcceptedTermsVersion = null;
        setUpdatedAt(Instant.now());
    }

    /**
     * Returns the newest terms version this account was shown a non-blocking notice for.
     *
     * @return the version string, or {@code null} if none was ever shown
     */
    public String getTermsLastSeenVersion() {
        return termsLastSeenVersion;
    }

    /**
     * Records that the account was shown the non-blocking notice for a version
     * (DEC-T15, scenario 4a), so the fallback banner stops reappearing for it.
     *
     * @param versionCode the version the notice was shown for
     */
    public void markTermsNoticeSeen(String versionCode) {
        this.termsLastSeenVersion = versionCode;
        setUpdatedAt(Instant.now());
    }

    /** @return the version whose cancellation this account still has to be told about, or {@code null} */
    public String getCancelledTermsNoticeVersion() {
        return cancelledTermsNoticeVersion;
    }

    /**
     * Marks the cancellation of {@code versionCode} as pending for this account
     * (DEC-T24), replacing an older pending one it never acknowledged.
     *
     * @param versionCode the version whose launch was just cancelled
     */
    public void flagCancelledTermsNotice(String versionCode) {
        this.cancelledTermsNoticeVersion = Objects.requireNonNull(versionCode, "versionCode is required");
        setUpdatedAt(Instant.now());
    }

    /**
     * Forgets that the non-blocking notice for {@code versionCode} was dismissed, but only if it
     * is the one on record: a relaunch of that code is news again, while a newer dismissal of a
     * different version must stay untouched.
     *
     * @param versionCode the version whose dismissal is being forgotten
     * @return {@code true} if that dismissal was on record and is now cleared
     */
    @SuppressWarnings("PMD.NullAssignment")
    public boolean clearTermsNoticeSeenIfMatches(String versionCode) {
        if (termsLastSeenVersion == null || !termsLastSeenVersion.equals(versionCode)) {
            return false;
        }
        // PMD NullAssignment: intentional - nothing counts as seen once the version is relaunched.
        this.termsLastSeenVersion = null;
        setUpdatedAt(Instant.now());
        return true;
    }

    /**
     * Clears the pending cancellation notice, but only if it is the one for
     * {@code versionCode}: a stale acknowledgement of an older cancellation
     * must not swallow a newer one (DEC-T24).
     *
     * @param versionCode the version the notice being cleared is about
     * @return {@code true} if a matching notice was pending and is now cleared
     */
    @SuppressWarnings("PMD.NullAssignment")
    public boolean clearCancelledTermsNoticeIfMatches(String versionCode) {
        if (cancelledTermsNoticeVersion == null || !cancelledTermsNoticeVersion.equals(versionCode)) {
            return false;
        }
        // PMD NullAssignment: intentional - nothing is pending once acknowledged.
        this.cancelledTermsNoticeVersion = null;
        setUpdatedAt(Instant.now());
        return true;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Snapshot of a {@code users} row taken right before one of its updates.
 * Read-only: the audit listener writes these rows, the application never does.
 * The password hash is deliberately not mapped.
 */
@Entity
@Immutable
@Table(name = "users_audit")
@SuppressWarnings({"PMD.TooManyFields", "PMD.AtLeastOneConstructor"})
public class UserAudit extends AuditRecord {

    /** Organization scope at the time of the snapshot, or null for platform. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** First names. */
    @Column(name = "first_names")
    private String firstNames;

    /** Last names. */
    @Column(name = "last_names")
    private String lastNames;

    /** Student file number, if any. */
    @Column(name = "legajo")
    private String legajo;

    /** Email address. */
    @Column(name = "email")
    private String email;

    /** Backup address copied by the audit listener. */
    @Column(name = "secondary_email")
    private String secondaryEmail;

    /** Whether the backup address was verified at the time of the snapshot. */
    @Column(name = "secondary_email_verified")
    private boolean secondaryEmailVerified;

    /** Google's id for the linked account at the time of the snapshot. */
    @Column(name = "google_sub")
    private String googleSub;

    /** Address Google reported at the time of the snapshot. */
    @Column(name = "google_email")
    private String googleEmail;

    /** Role of the user. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** Account status. */
    @Enumerated(EnumType.STRING)
    @Column(name = "account_status")
    private AccountStatus accountStatus;

    /** Whether the email was verified. */
    @Column(name = "email_verified")
    private boolean emailVerified;

    /** Whether the user must change the password. */
    @Column(name = "must_change_password")
    private boolean mustChangePassword;

    /** GitHub username, if linked. */
    @Column(name = "github_username")
    private String githubUsername;

    /** Reference to the profile picture. */
    @Column(name = "avatar_ref")
    private String avatarRef;

    /** Reference to the profile banner. */
    @Column(name = "banner_ref")
    private String bannerRef;

    /** Whether the user had not logged in yet. */
    @Column(name = "first_login")
    private boolean firstLogin;

    /** Whether the guided tour was completed. */
    @Column(name = "guided_tour_completed")
    private boolean guidedTourCompleted;

    /** Terms version accepted by the user. */
    @Column(name = "terms_version_accepted")
    private String acceptedTermsVersion;

    /** Instant the terms were accepted. */
    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

    /** Instant of the last password change. */
    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    /** Instant the user was logically deleted, if it was. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected UserAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the first names.
     *
     * @return the first names
     */
    public String getFirstNames() {
        return firstNames;
    }

    /**
     * Returns the last names.
     *
     * @return the last names
     */
    public String getLastNames() {
        return lastNames;
    }

    /**
     * Returns the student file number.
     *
     * @return the file number, or {@code null} when there is none
     */
    public String getLegajo() {
        return legajo;
    }

    /**
     * Returns the email address.
     *
     * @return the email
     */
    public String getEmail() {
        return email;
    }

    /** Returns the organization scope at the time of the snapshot. */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the backup address at the time of the snapshot.
     *
     * @return the address, or {@code null}
     */
    public String getSecondaryEmail() {
        return secondaryEmail;
    }

    /**
     * Whether the backup address was verified at the time of the snapshot.
     *
     * @return {@code true} when it was verified
     */
    public boolean isSecondaryEmailVerified() {
        return secondaryEmailVerified;
    }

    /**
     * Returns Google's id for the linked account at the time of the snapshot.
     *
     * @return the {@code sub}, or {@code null}
     */
    public String getGoogleSub() {
        return googleSub;
    }

    /**
     * Returns the address Google reported at the time of the snapshot.
     *
     * @return the address, or {@code null}
     */
    public String getGoogleEmail() {
        return googleEmail;
    }

    /**
     * Returns the role of the user.
     *
     * @return the role
     */
    public Role getRole() {
        return role;
    }

    /**
     * Returns the account status.
     *
     * @return the account status
     */
    public AccountStatus getAccountStatus() {
        return accountStatus;
    }

    /**
     * Tells whether the email was verified.
     *
     * @return {@code true} when it was
     */
    public boolean isEmailVerified() {
        return emailVerified;
    }

    /**
     * Tells whether the user had to change the password.
     *
     * @return {@code true} when a change was required
     */
    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    /**
     * Returns the GitHub username.
     *
     * @return the username, or {@code null} when none was linked
     */
    public String getGithubUsername() {
        return githubUsername;
    }

    /**
     * Returns the profile picture reference.
     *
     * @return the reference, or {@code null} when there was none
     */
    public String getAvatarRef() {
        return avatarRef;
    }

    /**
     * Returns the profile banner reference.
     *
     * @return the reference, or {@code null} when there was none
     */
    public String getBannerRef() {
        return bannerRef;
    }

    /**
     * Tells whether the user had not logged in yet.
     *
     * @return {@code true} before the first login
     */
    public boolean isFirstLogin() {
        return firstLogin;
    }

    /**
     * Tells whether the guided tour was completed.
     *
     * @return {@code true} when it was
     */
    public boolean isGuidedTourCompleted() {
        return guidedTourCompleted;
    }

    /**
     * Returns the terms version the user had accepted.
     *
     * @return the version, or {@code null} when none was accepted
     */
    public String getAcceptedTermsVersion() {
        return acceptedTermsVersion;
    }

    /**
     * Returns when the terms were accepted.
     *
     * @return the acceptance instant, or {@code null} when none was accepted
     */
    public Instant getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    /**
     * Returns when the password was last changed.
     *
     * @return the instant, or {@code null} if it was never changed
     */
    public Instant getPasswordChangedAt() {
        return passwordChangedAt;
    }

    /**
     * Returns when the user was logically deleted.
     *
     * @return the deletion instant, or {@code null} when the user was active
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }
}

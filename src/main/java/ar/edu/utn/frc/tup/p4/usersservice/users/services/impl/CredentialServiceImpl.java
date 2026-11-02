package ar.edu.utn.frc.tup.p4.usersservice.users.services.impl;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginAlertPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserProfileDetailsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/** {@link CredentialService} implementation: password storage and checks. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class CredentialServiceImpl implements CredentialService {

    /** Logs a failed access record, which never aborts the login. */
    private static final Logger LOG = LoggerFactory.getLogger(CredentialServiceImpl.class);

    /** Repository used to look up and persist accounts. */
    private final UserRepository repo;
    /** Resolves organization slugs for public authentication routes. */
    private final OrganizationRepository organizations;
    /** Encodes and matches password hashes. */
    private final PasswordEncoder encoder;
    /** Verifies passwords in constant time, account-exists or not. */
    private final UniformCostPasswordVerifier passwords;
    /** Records the first/last successful login (HU #4075). */
    private final UserProfileDetailsService profileDetails;
    /** Appends to the user's access history (HU #4068). */
    private final LoginHistoryService loginHistory;
    /** Rejects a missing address or the account's own main address as the Google backup address. */
    private final SecondaryEmailDomainPolicy domainPolicy;
    /** Writes the Google link events to the outbox. */
    private final GoogleAccountEvents googleEvents;

    /** Creates the credential service with its repositories and account collaborators.
     *
     * @param repositories user and organization repositories
     * @param passwordEncoder encodes and matches password hashes
     * @param passwordVerifier verifies passwords in constant time
     * @param userProfileDetailsService records the first/last successful login
     * @param loginHistoryService appends to the access history
     * @param secondaryDomainPolicy rejects a missing address or the account's own main address
     * @param googleAccountEvents writes the Google link events to the outbox
     */
    public CredentialServiceImpl(CredentialRepositories repositories, PasswordEncoder passwordEncoder,
                                 UniformCostPasswordVerifier passwordVerifier,
                                 UserProfileDetailsService userProfileDetailsService,
                                 LoginHistoryService loginHistoryService,
                                 SecondaryEmailDomainPolicy secondaryDomainPolicy,
                                 GoogleAccountEvents googleAccountEvents) {
        this.repo = repositories.users();
        this.organizations = repositories.organizations();
        this.encoder = passwordEncoder;
        this.passwords = passwordVerifier;
        this.profileDetails = userProfileDetailsService;
        this.loginHistory = loginHistoryService;
        this.domainPolicy = secondaryDomainPolicy;
        this.googleEvents = googleAccountEvents;
    }

    /** Resolves an active organization for public authentication.
     *
     * @implSpec Unknown and suspended slugs use the same 404 response.
     * @param slug public organization slug
     * @return the active organization's stable identity and slug
     */
    @Override
    @Transactional(readOnly = true)
    public OrganizationContext requireActiveOrganization(String slug) {
        if (slug == null || slug.isBlank()) {
            throw ApiException.routeNotFound();
        }
        return organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)
                .map(organization -> new OrganizationContext(organization.getId(), organization.getSlug()))
                .orElseThrow(ApiException::routeNotFound);
    }

    /** Locks recovery eligibility in the caller's transaction. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockEmergencyAdministrator(UUID userId) {
        return repo.lockEmergencyAdministrator(userId).isPresent();
    }

    /** Reads the role, so an account that is not an administrator is told apart before any durable work. */
    @Override
    @Transactional(readOnly = true)
    public boolean hasAdministratorRole(UUID userId) {
        return repo.hasAdministratorRole(userId);
    }

    /** Reads the state of a live account; a deleted or unknown one is not suspended. */
    @Override
    @Transactional(readOnly = true)
    public boolean isSuspended(UUID userId) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .map(user -> user.getAccountStatus() == AccountStatus.SUSPENDED)
                .orElse(false);
    }

    /** Snapshots eligible recipients in the caller's transaction. */
    @Override
    @Transactional(readOnly = true)
    public List<AlertRecipient> emergencyAlertRecipients(UUID userId, UUID organizationId) {
        return repo.emergencyAlertRecipients(userId, organizationId).stream()
                .map(user -> new AlertRecipient(user.getId(), user.getEmail())).toList();
    }

    /**
     * Not {@code Optional.filter(...)}: that shape only reaches the BCrypt when
     * the row exists, so an unknown e-mail answers ~100 ms faster than a
     * registered one and the timing tells them apart even though the RESULT
     * does not. See {@link UniformCostPasswordVerifier}.
     */
    @Override
    @Transactional(readOnly = true)
    public VerifiedCredentials verifyCredentials(String email, String plainPassword, UUID organizationId) {
        User u = repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(
                organizationId, email.toLowerCase(Locale.ROOT)).orElse(null);
        // Runs the BCrypt in BOTH branches; null hash means "no account".
        if (!passwords.matches(plainPassword, u == null ? null : u.getPasswordHash())) {
            return null;   // does not tell "does not exist" from "wrong password"
        }
        return new VerifiedCredentials(
                u.getId(), List.of(u.getRole()), u.getAccountStatus(),
                u.mustChangePassword(), u.getEmail(), u.getFirstNames(), u.getOrganizationId());
    }

    /** Validates the new password ({@link PasswordPolicy}) and persists it. */
    @Override
    @Transactional
    public void updatePassword(UUID userId, String newPlainPassword) {
        PasswordPolicy.validate(newPlainPassword);
        User u = repo.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::invalidCredentials);
        u.changePassword(encoder.encode(newPlainPassword));
        repo.save(u);
    }

    /** True if it matches; false for a wrong password or unknown id alike. */
    @Override
    @Transactional(readOnly = true)
    public boolean verifyPasswordOf(UUID userId, String plainPassword) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .map(u -> encoder.matches(plainPassword, u.getPasswordHash()))
                .orElse(false);
    }

    /** Row-sourced claims for issuing or refreshing a token (DEC-23). */
    @Override
    @Transactional(readOnly = true)
    public TokenData tokenData(UUID userId) {
        User u = repo.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::invalidCredentials);
        return new TokenData(List.of(u.getRole()), u.getAccountStatus(),
                u.mustChangePassword(), u.isFirstLogin(), u.getOrganizationId());
    }

    /** The account a delegated service token names, only when it is ACTIVE. */
    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveActor> findActiveActor(UUID userId) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .filter(account -> account.getAccountStatus() == AccountStatus.ACTIVE)
                .map(account -> new ActiveActor(account.getId(), account.getOrganizationId()));
    }

    /** True when the verified backup address is the linked Google address. */
    @Override
    @Transactional(readOnly = true)
    public boolean isGoogleBackup(UUID userId) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .filter(account -> account.isSecondaryEmailVerified() && account.getSecondaryEmail() != null
                        && account.getSecondaryEmail().equalsIgnoreCase(account.getGoogleEmail()))
                .isPresent();
    }

    /** True only for an existing organization that is ACTIVE. */
    @Override
    @Transactional(readOnly = true)
    public boolean isOrganizationActive(UUID organizationId) {
        return organizations.findById(organizationId)
                .filter(organization -> organization.getStatus() == Organization.Status.ACTIVE)
                .isPresent();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public OptionalInt organizationTrustedDevicesLimit(UUID userId) {
        return repo.findById(userId)
                .map(User::getOrganizationId)
                .flatMap(organizations::findById)
                .map(Organization::getTrustedDevicesMax)
                .map(OptionalInt::of)
                .orElseGet(OptionalInt::empty);
    }

    /** Data to start a password reset, or null if the email is unknown. */
    @Override
    @Transactional(readOnly = true)
    public ResetData findForPasswordReset(String email, UUID organizationId) {
        return repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, email.toLowerCase(Locale.ROOT))
                .map(u -> new ResetData(u.getId(), u.getEmail(), u.getFirstNames()))
                .orElse(null);
    }

    /** Backup mailbox, or an empty one when the account has none. */
    @Override
    @Transactional(readOnly = true)
    public BackupMailbox backupMailbox(UUID userId) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .map(u -> new BackupMailbox(u.getEmail(), u.getFirstNames(),
                        u.getSecondaryEmail(), u.isSecondaryEmailVerified()))
                .orElse(new BackupMailbox(null, null, null, false));
    }

    /** Looks the account up by Google's account id only, never by an address. */
    @Override
    @Transactional(readOnly = true)
    public Optional<GoogleAccount> findByGoogleSub(String googleSub, UUID organizationId) {
        return repo.findByOrganizationIdAndGoogleSubAndDeletedAtIsNull(organizationId, googleSub)
                .map(u -> new GoogleAccount(u.getId(), u.getAccountStatus(), u.getEmail(), u.getFirstNames(),
                        u.mustChangePassword()));
    }

    /**
     * Moves the stored Google address (and the backup address that mirrors it) to the one Google
     * reports now, or refuses without changing anything when that address cannot be a backup.
     */
    @Override
    @Transactional
    public void followGoogleEmail(UUID userId, String googleSub, String email) {
        User u = repo.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::invalidCredentials);
        String previous = u.getGoogleEmail();
        // On purpose, not a bug: on the main e-mail the account's address counts, so a new Google address is ignored.
        if (!googleSub.equals(u.getGoogleSub()) || email.equals(previous) || u.isGoogleOnMainEmail()) {
            return;
        }
        if (unusableAsBackup(u, email)) {
            throw ApiException.googleEmailUnusable();
        }
        String backup = u.getSecondaryEmail();
        if (backup == null) {
            u.updateGoogleEmail(email);
        } else if (backup.equals(previous)) {
            u.moveGoogleEmail(email);
        } else {
            // The database check forbids this row. If it ever exists, do not touch it.
            throw ApiException.googleEmailUnusable();
        }
        try {
            repo.saveAndFlush(u);
        } catch (DataIntegrityViolationException conflict) {
            ApiException unusable = ApiException.googleEmailUnusable();
            unusable.initCause(conflict);
            throw unusable;
        }
        googleEvents.emailUpdated(userId, googleSub, previous, email);
    }

    private boolean unusableAsBackup(User u, String email) {
        try {
            domainPolicy.reject(email, u.getEmail());
        } catch (ApiException rejected) {
            return true;
        }
        // The main or the backup address of another account: neither can become this account's backup.
        return repo.takenBySomeoneElse(u.getOrganizationId(), email, u.getId());
    }

    /**
     * Delegates to the extended-profile module (HU #4075). Never throws: the
     * access timestamps are secondary to the login itself, and by now the 2FA
     * challenge is already consumed. A duplicate-key race between two first
     * logins is retried once, where the row now exists and it becomes an update.
     */
    @Override
    public void recordLogin(UUID userId) {
        try {
            profileDetails.recordAccess(userId);
        } catch (DataIntegrityViolationException race) {
            retryRecordLogin(userId);
        } catch (RuntimeException failure) {
            LOG.warn("PROFILE_ACCESS_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    /**
     * HU #4068 & #4076 - records the login access history and, per the policy,
     * its new-device alert. Best-effort: the history writer swallows failures
     * internally, so a secondary alert feature can never fail a login whose
     * second factor is already consumed.
     */
    @Override
    public void recordLoginHistory(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        loginHistory.recordLoginHistory(userId, client, policy);
    }

    private void retryRecordLogin(UUID userId) {
        try {
            profileDetails.recordAccess(userId);
        } catch (RuntimeException failure) {
            LOG.warn("PROFILE_ACCESS_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }
}

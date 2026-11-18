package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountCreatedByAdminPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.RoleChangedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TourCompletedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminContactResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminDeactivationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.DismissCancelledTermsNoticeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitAuthorResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Business rules of the users module: profiles, onboarding, deactivation,
 * role changes and manual registration.
 */
// Comments kept whole: the javadoc here carries either one @param per
// component or the decision record behind the method, and trimming it to six
// lines would drop exactly what stops the next edit from breaking it.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
@Service
public class UserService {

    /** Outbox aggregate type of every event this service publishes about an account. */
    private static final String USER_AGGREGATE = "user";
    /** Maximum number of accounts returned by one directory page. */
    private static final int MAX_DIRECTORY_PAGE_SIZE = 100;
    /** Maximum number of characters accepted in a directory search. */
    private static final int MAX_DIRECTORY_SEARCH_TERM_LENGTH = 100;

    /** Width of every {@code terms_*_version} column on {@code users}, mirroring {@code version_code}. */
    private static final int MAX_VERSION_CODE_LENGTH = DismissCancelledTermsNoticeRequest.MAX_VERSION_CODE_LENGTH;

    /** User data repository. */
    private final UserRepository repo;
    /** Credential verification service. */
    private final CredentialService credentials;
    /** Password encoder. */
    private final PasswordEncoder encoder;
    /** Ephemeral token service (2FA, one-time tokens). */
    private final EphemeralTokenService ephemeral;
    /** Revokes agent tokens when an account is deactivated or changes role. */
    private final AgentTokenRevoker agentTokens;
    /** Publisher of account lifecycle events. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;
    /** Reads the current ACTIVE terms version (DEC-T01/T05: versionable, not a fixed property). */
    private final TermsVersionService termsVersions;
    /** Git provider link service. */
    private final GitProviderLinkService gitLinks;
    /** Presigns the avatar and banner read URLs. */
    private final ProfileImageStorage images;
    /** The terms-acceptance event log (DEC-T13). */
    private final TermsAcceptanceRecorder termsLog;
    /** Clock used to stamp acceptance/revocation events, for testability. */
    private final Clock clock;
    /** Opaque reference of an account, for public URLs. */
    private final PublicRefCodec publicRefs;
    /** Publishes the directory copy of an account. */
    private final UserUpsertedPublisher userUpserted;

    /** Effective permissions of the acting person. */
    private final ActorPermissions permissions;

    /** Serializes platform/organization primary-email claims. */
    @Autowired
    private UserEmailScopeGuard emailScopeGuard;

    /** Resolves the public slug projected by /me. */
    @Autowired
    private OrganizationRepository organizationRepository;

    /** Keeps an organization from losing its last administrator. */
    @Autowired
    private AdministratorGuard administrators;

    /** Gives a new account the pack of its role. */
    @Autowired
    private InitialPackAssignment initialPacks;

    /** Applies the selected organization's primary-email policy to manual account creation. */
    @Autowired
    private InstitutionalEmailPolicy institutionalEmailPolicy;

    /**
     * Creates the service with its identity, terms, and account collaborators.
     * @param repository the user repository
     * @param credentialService the credential service
     * @param passwordEncoder the password encoder
     * @param ephemeralTokenService the service for ephemeral tokens
     * @param eventPublisher the account event publisher
     * @param topicProperties Kafka topic names
     * @param termsVersionService reads the current ACTIVE terms version
     * @param gitLinkService manages provider links and onboarding
     * @param imageStorage profile image storage
     * @param termsAcceptanceRecorder the terms-acceptance event log
     * @param systemClock clock used to stamp acceptance/revocation events
     * @param actorPermissions effective permissions of the acting person
     * @param publicRefCodec opaque reference of an account
     * @param userUpsertedPublisher publishes the directory copy of an account
     * @param agentTokenRevoker revokes agent tokens when an account is deactivated or changes role
     */
    // 13 dependencies: one @param per field exceeds PMD's 6-line CommentSize cap.
    public UserService(UserRepository repository, CredentialService credentialService,
                       PasswordEncoder passwordEncoder, EphemeralTokenService ephemeralTokenService,
                       AccountEventPublisher eventPublisher,
                       KafkaTopicsProperties topicProperties,
                       TermsVersionService termsVersionService,
                       GitProviderLinkService gitLinkService, ProfileImageStorage imageStorage,
                       TermsAcceptanceRecorder termsAcceptanceRecorder, Clock systemClock,
                       ActorPermissions actorPermissions, PublicRefCodec publicRefCodec,
                       UserUpsertedPublisher userUpsertedPublisher,
                       AgentTokenRevoker agentTokenRevoker) {
        this.repo = repository;
        this.agentTokens = agentTokenRevoker;
        this.credentials = credentialService;
        this.encoder = passwordEncoder;
        this.ephemeral = ephemeralTokenService;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.termsVersions = termsVersionService;
        this.gitLinks = gitLinkService;
        this.images = imageStorage;
        this.termsLog = termsAcceptanceRecorder;
        this.clock = systemClock;
        this.permissions = actorPermissions;
        this.publicRefs = publicRefCodec;
        this.userUpserted = userUpsertedPublisher;
    }

    /**
 * RF-ROL-06 step 4 - the audit event of a deactivation, on the topic this
 * service owns. Nobody else reads the users table, so without this event
 * the rest of the platform never learns that an account is gone.
 *
 * @param userId        the id of the deactivated account
 * @param role          the account role at the time of deactivation
 * @param deactivatedBy the id of the operator who performed it
 * @param deactivatedAt when the deactivation was committed
 */
    public record AccountDeactivatedPayload(String userId, String role, String deactivatedBy,
                                            String deactivatedAt) {
        /**
 * Validates that no field is null.
 *
 * @param userId        the id of the deactivated account
 * @param role          the account role at the time of deactivation
 * @param deactivatedBy the id of the operator who performed it
 * @param deactivatedAt when the deactivation was committed
 */
        // 4 components: one @param per component exceeds PMD's 6-line cap.
        public AccountDeactivatedPayload {
            Objects.requireNonNull(userId, "userId is required");
            Objects.requireNonNull(role, "role is required");
            Objects.requireNonNull(deactivatedBy, "deactivatedBy is required");
            Objects.requireNonNull(deactivatedAt, "deactivatedAt is required");
        }
    }

    /**
     * Returns the current account using its persisted namespace.
     * @param id account identifier
     * @return the current account profile and legal notices
     */
    @Transactional(readOnly = true)
    public UserMeResponse me(UUID id) {
        User user = find(id);
        return me(id, user.getOrganizationId(), () -> gitLinks.isLinkRequired(user.getOrganizationId()));
    }

    /**
     * Returns the current account only in the supplied organization namespace.
     * @param id account identifier
     * @param organizationId trusted organization scope, or null for platform accounts
     * @return the current account profile and legal notices
     */
    @Transactional(readOnly = true)
    public UserMeResponse me(UUID id, UUID organizationId) {
        return me(id, organizationId, () -> gitLinks.isLinkRequired(organizationId));
    }

    /**
     * Uses an already-evaluated lazily supplied Git-link rule for this request.
     * @param id account identifier
     * @param linkRequired lazily evaluated Git-link requirement
     * @return the current account profile and legal notices
     */
    @Transactional(readOnly = true)
    public UserMeResponse me(UUID id, Supplier<Boolean> linkRequired) {
        User user = find(id);
        return me(id, user.getOrganizationId(), linkRequired);
    }

    /**
     * Returns terms notices and profile data from the trusted organization scope.
     * @param id account identifier
     * @param organizationId trusted organization scope, or null for platform accounts
     * @param linkRequired lazily evaluated Git-link requirement
     * @return the current account profile and legal notices
     */
    @Transactional(readOnly = true)
    // The legal-notice branches preserve independent active, scheduled, and cancellation notices.
    @SuppressWarnings("PMD.CognitiveComplexity")
    public UserMeResponse me(UUID id, UUID organizationId, Supplier<Boolean> linkRequired) {
        User u = findInOrganization(organizationId, id);
        Organization organization = u.getOrganizationId() == null ? null
                : organizationRepository.findById(u.getOrganizationId()).orElse(null);
        TermsVersion active = termsVersions.getActiveVersion().orElse(null);
        boolean reacceptanceRequired = active != null && (
                u.getAcceptedTermsVersion() == null
                || (active.getEnforcementDate() != null
                        && !active.getEnforcementDate().isAfter(clock.instant())
                        && !active.getVersionCode().equals(u.getAcceptedTermsVersion())));
        boolean newerActiveAvailable = active != null
                && !active.getVersionCode().equals(u.getAcceptedTermsVersion())
                && !active.getVersionCode().equals(u.getTermsLastSeenVersion())
                && !reacceptanceRequired;
        TermsVersion scheduled = termsVersions.getScheduledVersion().orElse(null);
        String scheduledCode = scheduled == null ? null : scheduled.getVersionCode();
        boolean scheduledNewsAvailable = !reacceptanceRequired && scheduledCode != null
                && !scheduledCode.equals(u.getAcceptedTermsVersion())
                && !scheduledCode.equals(u.getTermsLastSeenVersion())
                && !scheduledCode.equals(u.getPreAcceptedTermsVersion());
        boolean cancelledNewsAvailable = !reacceptanceRequired && u.getCancelledTermsNoticeVersion() != null;
        boolean newerTermsAvailable = newerActiveAvailable || scheduledNewsAvailable || cancelledNewsAvailable;
        return new UserMeResponse(u.getId().toString(), u.getFirstNames(), u.getLastNames(),
                u.getLegajo(), u.getEmail(), u.getRole(), u.getAccountStatus(),
                u.mustChangePassword(), u.isFirstLogin(), u.isGuidedTourCompleted(),
                u.getGithubUsername(), u.getAvatarRef(), images.readUrl(u.getAvatarRef()),
                u.getBannerRef(), images.readUrl(u.getBannerRef()),
                u.isEmailVerified(), u.getCreatedAt(),
                u.getTermsAcceptedAt(), u.getAcceptedTermsVersion(), u.getPasswordChangedAt(),
                u.getSecondaryEmail(), u.isSecondaryEmailVerified(),
                u.isGoogleLinked(), u.getGoogleEmail(),
                u.getOrganizationId() == null ? null : u.getOrganizationId().toString(),
                organization == null ? null : organization.getSlug(),
                active == null ? null : active.getVersionCode(),
                active == null ? null : active.getEnforcementDate(),
                reacceptanceRequired, newerTermsAvailable, u.getPreAcceptedTermsVersion(),
                u.getCancelledTermsNoticeVersion(), u.getTermsLastSeenVersion(), scheduledCode,
                scheduled == null ? null : scheduled.getUpdatedAt().toString(),
                u.getRole() == Role.STUDENT && linkRequired.get(),
                organization == null ? Mascot.NONE : organization.mascotFor(u.getRole()));
    }

    /**
     * Releases an eligible student when the Git-link requirement was lifted.
     * @param id account identifier
     * @param linkRequired lazily evaluated Git-link requirement
     */
    @Transactional
    public void releaseOnboardingIfReady(UUID id, Supplier<Boolean> linkRequired) {
        User u = find(id);
        if (u.isFirstLogin() && u.getRole() == Role.STUDENT && u.getAccountStatus() == AccountStatus.ACTIVE) {
            gitLinks.closeOnboardingIfReady(u, linkRequired);
        }
    }

    /** Returns the effective Git-link requirement for student onboarding.
     * @param organizationId organization whose requirement is read
     * @return true when students of that organization must link a Git provider
     */
    public boolean gitLinkRequired(UUID organizationId) {
        return gitLinks.isLinkRequired(organizationId);
    }

    /**
     * Returns another user's profile. PROFESSOR and GESTOR see the public
     * fields only; ADMIN also sees {@code email}, {@code legajo},
     * {@code accountStatus}, {@code role} and {@code createdAt}. A service
     * caller with the dedicated scope may see only {@code legajo} in addition
     * to the public fields.
     *
     * <p>CA2: a STUDENT never reaches this — not even for their own id, which
     * is what {@link #me} is for — so it is rejected before the target is
     * even looked up. {@code actorId} is {@code null} for a service caller;
     * its scope was already checked in the controller, and services have no
     * row in this table to look a role up on, so a service caller gets the
     * public fields only.
     *
     * @param actorId the id of the caller, or {@code null} for a service caller
     * @param id      the target user id
     * @param serviceCanReadLegajo whether the service caller has the dedicated legajo scope
     * @return the profile data, scoped to the caller's role
     */
    @Transactional(readOnly = true)
    public ProfileResponse profile(UUID actorId, UUID id, boolean serviceCanReadLegajo) {
        UUID organizationId = actorId == null ? find(id).getOrganizationId() : find(actorId).getOrganizationId();
        return profile(actorId, id, serviceCanReadLegajo, organizationId);
    }

    /** Returns a profile only when the target belongs to the supplied namespace.
     * @param actorId person caller, or null for a service
     * @param id target account identifier
     * @param serviceCanReadLegajo service permission for the legajo field
     * @param organizationId trusted organization scope
     * @return the visible profile fields
     */
    @Transactional(readOnly = true)
    public ProfileResponse profile(UUID actorId, UUID id, boolean serviceCanReadLegajo, UUID organizationId) {
        if (actorId != null) {
            permissions.requireAny(actorId, UsersPermissions.USERS_READ, UsersPermissions.DIRECTORY_READ);
        }
        User u = findInOrganization(organizationId, id);
        // One branch per audience, so the ADMIN-only fields are decided in one
        // place and can never leak to a caller that only holds users.legajo.read.
        if (actorId != null && permissions.readsEveryRole(actorId)) {
            return profileOf(u, u.getEmail(), u.getLegajo(), u.getAccountStatus(),
                    u.getRole(), u.getCreatedAt());
        }
        String legajo = actorId == null && serviceCanReadLegajo ? u.getLegajo() : null;
        return profileOf(u, null, legajo, null, null, null);
    }

    /**
     * Returns the profile a teacher sees of a student of a cohort the teacher teaches: the public fields
     * plus {@code email} and {@code legajo}. The relation to the cohort is verified by the caller, never here;
     * {@code account_status}, {@code role} and {@code created_at} stay {@code null}.
     *
     * @param organizationId trusted organization of both accounts
     * @param id the student account
     * @return the profile fields a cohort teacher may see
     */
    @Transactional(readOnly = true)
    public ProfileResponse cohortStudentProfile(UUID organizationId, UUID id) {
        User u = findInOrganization(organizationId, id);
        return profileOf(u, u.getEmail(), u.getLegajo(), null, null, null);
    }

    /**
     * Builds a profile from the public fields of the account plus the
     * restricted ones the caller was allowed to see.
     *
     * @param u             the account whose profile is returned
     * @param email         the email, or {@code null} when the caller may not see it
     * @param legajo        the legajo, or {@code null} when the caller may not see it
     * @param accountStatus the status, or {@code null} when the caller may not see it
     * @param role          the role, or {@code null} when the caller may not see it
     * @param createdAt     the creation instant, or {@code null} when the caller may not see it
     * @return the profile response
     */
    private ProfileResponse profileOf(User u, String email, String legajo, AccountStatus accountStatus,
                                      Role role, Instant createdAt) {
        return new ProfileResponse(u.getId().toString(), publicRefs.encode(u.getId()),
                u.getFirstNames(), u.getLastNames(),
                u.getGithubUsername(), u.getAvatarRef(), images.readUrl(u.getAvatarRef()),
                email, legajo, accountStatus, role, createdAt);
    }

    /**
     * Resolves the account id of an identifier that came from a URL: the
     * account's UUID or its opaque public reference.
     *
     * @param idOrRef id or public reference of an account
     * @return the account id
     */
    public UUID resolveId(String idOrRef) {
        return publicRefs.resolve(idOrRef);
    }

    /**
     * Same as {@link #profile(UUID, UUID, boolean)}, for an id that came from a URL: it may be the
     * account's UUID or its opaque public reference.
     *
     * @param actorId id of the authenticated person, or {@code null} for a service caller
     * @param idOrRef id or public reference of the account whose profile is requested
     * @param serviceCanReadLegajo whether a service caller was granted the legajo scope
     * @return the profile data, scoped to the caller's role
     */
    @Transactional(readOnly = true)
    public ProfileResponse profile(UUID actorId, String idOrRef, boolean serviceCanReadLegajo) {
        return profile(actorId, publicRefs.resolve(idOrRef), serviceCanReadLegajo);
    }

    /**
     * Returns the GitHub author identity for a service caller.
     *
     * @param id id of the account whose GitHub author identity is requested
     * @return username and stored GitHub author email, if linked
     */
    @Transactional(readOnly = true)
    public GitAuthorResponse gitAuthor(UUID id) {
        return gitLinks.gitAuthor(id);
    }

    /** Returns GitHub author metadata only for a user in the supplied namespace.
     * @param id account identifier
     * @param organizationId trusted organization scope
     * @return GitHub author metadata
     */
    @Transactional(readOnly = true)
    public GitAuthorResponse gitAuthor(UUID id, UUID organizationId) {
        findInOrganization(organizationId, id);
        return gitLinks.gitAuthor(id);
    }

    /**
 * Active accounts, newest first. Whoever reads and manages every role sees every account;
 * any other holder of {@code users.users.read} or {@code users.directory.read} sees only
 * PROFESSOR and GESTOR. Without either permission the call is denied.
 *
 * @param actorId the id of the operator requesting the list
 * @return the directory rows, newest first
 */
    @Transactional(readOnly = true)
    public List<UserListItemResponse> list(UUID actorId) {
        return list(actorId, find(actorId).getOrganizationId());
    }

    /** Lists accounts only in the trusted namespace of the request.
     * @param actorId authenticated person identifier
     * @param organizationId trusted organization scope, or null for platform accounts
     * @return active directory rows
     */
    @Transactional(readOnly = true)
    public List<UserListItemResponse> list(UUID actorId, UUID organizationId) {
        permissions.requireAny(actorId, UsersPermissions.USERS_READ, UsersPermissions.DIRECTORY_READ);
        List<User> users = permissions.readsEveryRole(actorId)
                ? repo.findByOrganizationIdAndDeletedAtIsNullOrderByCreatedAtDesc(organizationId)
                : repo.findByOrganizationIdAndRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(
                        organizationId, List.of(Role.PROFESSOR, Role.GESTOR));
        return users.stream()
                .map(u -> UserListRows.of(u, publicRefs, images))
                .toList();
    }

    /** Searches and paginates the same role-scoped account directory as {@link #list(UUID, UUID)}.
     * @param actorId authenticated person identifier
     * @param organizationId trusted organization scope
     * @param query name, e-mail, or legajo search term
     * @param page zero-based page index
     * @param size requested page size
     * @return one page of visible account records
     */
    @Transactional(readOnly = true)
    public UserListPageResponse searchDirectory(UUID actorId, UUID organizationId, String query, int page, int size) {
        permissions.requireAny(actorId, UsersPermissions.USERS_READ, UsersPermissions.DIRECTORY_READ);
        if (page < 0 || size < 1 || size > MAX_DIRECTORY_PAGE_SIZE
                || (long) page * size > Integer.MAX_VALUE) {
            throw ApiException.validation("Page must be non-negative and page size must be between 1 and 100.");
        }
        String normalizedQuery = query == null ? "" : query.trim();
        String term = normalizedQuery.isEmpty() ? null : normalizedQuery;
        if (term != null && term.length() > MAX_DIRECTORY_SEARCH_TERM_LENGTH) {
            throw ApiException.validation("Search term must be at most 100 characters.");
        }
        List<Role> visibleRoles = permissions.readsEveryRole(actorId)
                ? List.of(Role.values()) : List.of(Role.PROFESSOR, Role.GESTOR);
        Page<User> result = repo.searchOrganizationDirectory(organizationId, visibleRoles, term,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("email"))));
        List<UserListItemResponse> items = result.getContent().stream()
                .map(user -> UserListRows.of(user, publicRefs, images))
                .toList();
        return new UserListPageResponse(items, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * Other active administrators, for the staff chat (DEC-57). Names only.
     *
     * @param callerId the account asking, never part of the answer
     * @param organizationId trusted organization of the caller, or null for platform accounts
     * @return the active administrators of that namespace except the caller, by last and first names
     */
    @Transactional(readOnly = true)
    public List<AdminContactResponse> adminContacts(UUID callerId, UUID organizationId) {
        return repo.adminContacts(callerId, organizationId).stream()
                .map(u -> new AdminContactResponse(u.getId().toString(), u.getFirstNames(), u.getLastNames()))
                .toList();
    }

    /**
     * DEC-GL-11: marks the guided tour only. first_login is cleared by
     * closeOnboardingIfReady (DEC-GL-14) when the account is ready.
     *
     * @param id     the user id
     * @param tourOk whether the guided tour was completed
     */
    @Transactional
    public void completeOnboarding(UUID id, boolean tourOk) {
        completeOnboarding(id, find(id).getOrganizationId(), tourOk);
    }

    /** Records onboarding for an account in its trusted request namespace.
     * @param id authenticated user identifier
     * @param organizationId trusted organization scope, or null for platform
     * @param tourOk whether the guided tour was completed
     */
    @Transactional
    public void completeOnboarding(UUID id, UUID organizationId, boolean tourOk) {
        User u = findInOrganization(organizationId, id);
        // Only the false -> true transition is news: the endpoint may be
        // called again and Notifications must not see the tour finish twice.
        boolean alreadyCompleted = u.isGuidedTourCompleted();
        u.completeOnboarding(tourOk);
        // Before closeOnboardingIfReady: it may publish PROFILE_COMPLETED, and
        // the contract promises TOUR_COMPLETED reaches the broker first.
        if (!alreadyCompleted) {
            events.publish(topics.usersEvents(), id.toString(), "TOUR_COMPLETED", 1,
                    USER_AGGREGATE, id, new TourCompletedPayload(id.toString(), Instant.now().toString()));
        }
        gitLinks.closeOnboardingIfReady(u);
        repo.save(u);
    }

    /**
 * It crosses both modules with NO network in between: the reinforced confirmation
 * (password again + 2FA) belongs to auth/, the business rules to users/.
 *
 * <p>SPEC §16.3 writes the reinforcement under "baja reforzada de ADMIN",
 * and it used to be applied only when the TARGET was an ADMIN. It applies
 * to every target now. What the reinforcement protects against is a stolen
 * session, and a stolen session deactivating fifty STUDENT accounts is not
 * a smaller incident than one deactivating a single ADMIN — the deletion is
 * logical, but every one of those people is locked out until somebody
 * notices. The target's role changes what is at stake for the PLATFORM
 * (hence the last-ADMIN lock, which stays ADMIN-only); it does not change
 * how sure we have to be about WHO is asking.
 *
 * <p>It costs nothing to widen: the screen already ran the three-step flow
 * for every target and already collected a real code, so this only makes
 * the service check what the UI was always sending.
 *
 * <p>The second factor is verified HERE and not in a filter: the code is
 * single-use, so consuming it has to happen in the same transaction that
 * performs the deactivation. Verifying it earlier would burn the code on a
 * request that then fails a business rule — which is why it goes LAST, after
 * every check that can reject: the role checks, the written confirmation,
 * the password and the last-ADMIN lock.
 *
 * <p>That ordering is not cosmetic. The consume happens in Redis, which
 * {@code @Transactional} does not roll back, so any rejection placed after
 * it costs the operator a valid code and a fresh challenge for an operation
 * that never took place.
 *
 * <p>It reaches {@code auth/} through {@link EphemeralTokenService} and not
 * through {@code SecondFactorProvider} or {@code TokenStore} directly: SPEC
 * §5.3 rule U4 makes that interface the only one {@code users/} may import
 * from {@code auth/}.
 *
 * @param actorId  the id of the operator performing the deactivation
 * @param targetId the id of the account being deactivated
 * @param req      the reinforced confirmation (username, password and 2FA code)
 */
    // Security ordering rationale exceeds PMD's 6-line CommentSize cap.
    // READ_COMMITTED so the administrator count sees what other deactivations committed while this one waited.
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deactivate(UUID actorId, UUID targetId, AdminDeactivationRequest req) {
        deactivate(actorId, targetId, req, find(actorId).getOrganizationId());
    }

    /** Deactivates a target only inside the authenticated organization's namespace.
     * @param actorId person performing the operation
     * @param targetId target account
     * @param req reinforced identity confirmation
     * @param organizationId trusted organization scope
     */
    // Keep authorization, identity checks, second-factor consumption, and last-admin guards ordered.
    @SuppressWarnings({"PMD.PreserveStackTrace", "PMD.CognitiveComplexity"})
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deactivate(UUID actorId, UUID targetId, AdminDeactivationRequest req, UUID organizationId) {
        User target = findInOrganization(organizationId, targetId);
        findInOrganization(organizationId, actorId);

        // Without whole-organization scope the actor manages PROFESSOR and GESTOR accounts only.
        if (!permissions.managesEveryRole(actorId) && target.getRole() != Role.PROFESSOR && target.getRole() != Role.GESTOR) {
            throw ApiException.accessDenied();
        }

        if (actorId.equals(targetId)) {
            if (target.getRole() == Role.GESTOR) {
                throw ApiException.cannotDeactivateSelf("A GESTOR cannot deactivate their own account.",
                        Role.GESTOR.name());
            }
            if (target.getRole() == Role.ADMIN) {
                throw ApiException.cannotDeactivateSelf("An ADMIN cannot deactivate their own account.",
                        Role.ADMIN.name());
            }
            throw ApiException.validation("You cannot deactivate your own account.");
        }

        // ---- RF-ROL-06 step 1: reinforced identity. EVERY target. ----------
        // RF-ROL-06 / DEC-11: written confirmation, not just a button.
        if (!target.getEmail().equalsIgnoreCase(req.usernameConfirmation())) {
            throw ApiException.invalidValue(
                    "Enter the exact username of the account you are deactivating to confirm.",
                    "username_confirmation");
        }
        if (!credentials.verifyPasswordOf(actorId, req.password())) {
            throw ApiException.invalidCredentials();
        }

        // The password alone proves nothing that a stolen session does not
        // already have: the point of the second factor is that whoever is
        // asking still holds the operator's mailbox. The challenge is the one
        // the screen triggers right before this call, through the normal login
        // endpoint.
        //
        // The field was in the DTO from day one, @NotBlank, and nothing ever
        // read it: any six characters passed. The screen collected a real code
        // and even handled `invalid-code`, an error this service could not
        // return.
        // ---- step 2: system integrity. ADMIN-only, and that IS about role. --
        // DEC-20 rule 5: the count goes WITH A LOCK, in this same transaction.
        //
        // It runs BEFORE the second factor is consumed, and the order is the
        // whole point: the code is single-use and lives in Redis, which
        // @Transactional cannot roll back. Consuming it first meant that an
        // operator rejected by this lock lost a perfectly valid code and had to
        // request a fresh challenge to retry something that never happened.
        // The lock is a business rule like the ones above it, so it belongs on
        // the same side of the consume as they are.
        List<UUID> activeAdmins = organizationId == null
                ? repo.lockActive(Role.ADMIN) : repo.lockActiveForOrganization(organizationId, Role.ADMIN);
        if (target.getRole() == Role.ADMIN && activeAdmins.size() <= 1) {
            throw ApiException.lastAdmin();
        }
        // D-P2: the last active holder of the system ORG_ADMIN pack of an organization stays.
        if (target.getOrganizationId() != null) {
            try {
                administrators.requireRemainsWithout(target.getOrganizationId(), targetId);
            } catch (PermissionRuleException e) {
                throw ApiException.lastOrgAdmin();
            }
        }

        ephemeral.verifySecondFactor(actorId, req.twoFactorCode());

        // DEC-GL-17: free the provider accounts before the row is deactivated.
        gitLinks.unlinkAllActive(targetId);

        target.deactivate();
        repo.save(target);

        // Deactivation closes every active session owned by the account
        // — the gateway's RedisSessionRepository says so in its own javadoc, and
        // it was the half that was missing. Without it the person keeps working
        // with the access token they already hold for up to a full access-ttl
        // (10 min), because the gateway's AccountStateGuard reads `est` FROM THE
        // TOKEN, not from this table. It also kills the refresh: AuthService
        // step 3 rejects a refresh whose session no longer exists.
        //
        // Run after commit, not here: a concurrent login between this line and
        // the commit could still read the pre-deactivation row, issue a session,
        // and never see it revoked. Deleting after commit closes that window —
        // any session created before the commit is gone once it lands, and any
        // login after the commit already sees the deactivated row.
        deleteSessionAfterCommit(targetId);
        agentTokens.revokeAllForUser(targetId, AgentTokenRevoker.Reason.ACCOUNT_DEACTIVATED);

        events.publish(topics.usersEvents(), targetId.toString(), "ACCOUNT_DEACTIVATED", 1,
                USER_AGGREGATE, targetId,
                new AccountDeactivatedPayload(targetId.toString(), target.getRole().name(),
                        actorId.toString(), target.getDeletedAt().toString()));
        userUpserted.publish(target);
    }

    /**
 * Changes the role of an account, enforcing the GESTOR scope and the
 * last-ADMIN lock.
 *
 * @param actorId  the id of the operator performing the change
 * @param targetId the id of the account whose role changes
 * @param newRole  the new role
 */
    @Transactional
    public void changeRole(UUID actorId, UUID targetId, Role newRole) {
        changeRole(actorId, targetId, newRole, find(actorId).getOrganizationId());
    }

    /** Changes a target role only inside the authenticated organization's namespace.
     * @param actorId person performing the operation
     * @param targetId target account
     * @param newRole requested role
     * @param organizationId trusted organization scope
     */
    @Transactional
    public void changeRole(UUID actorId, UUID targetId, Role newRole, UUID organizationId) {
        User target = findInOrganization(organizationId, targetId);
        findInOrganization(organizationId, actorId);

        // A GESTOR can only move PROFESSOR/GESTOR accounts between those two
        // roles: it can neither touch an existing ADMIN or STUDENT, nor grant
        // ADMIN or STUDENT.
        boolean outOfScope = (target.getRole() != Role.PROFESSOR && target.getRole() != Role.GESTOR)
                || (newRole != Role.PROFESSOR && newRole != Role.GESTOR);
        if (!permissions.managesEveryRole(actorId) && outOfScope) {
            throw ApiException.accessDenied();
        }

        if (!permissions.managesEveryRole(actorId) && actorId.equals(targetId)) {
            throw ApiException.cannotChangeOwnRole("A GESTOR cannot change their own role.", Role.GESTOR.name());
        }

        List<UUID> activeAdmins = organizationId == null
                ? repo.lockActive(Role.ADMIN) : repo.lockActiveForOrganization(organizationId, Role.ADMIN);
        if (target.getRole() == Role.ADMIN && newRole != Role.ADMIN && activeAdmins.size() <= 1) {
            throw ApiException.lastAdmin();
        }
        Role oldRole = target.getRole();
        target.changeRole(newRole);
        repo.save(target);

        events.publish(topics.identityAuditEvents(), targetId.toString(), "ROLE_CHANGED", 1,
                USER_AGGREGATE, targetId,
                new RoleChangedPayload(targetId.toString(), oldRole.name(), newRole.name(),
                        actorId.toString()));
        userUpserted.publish(target);

        // Same reasoning as deactivate() (DEC-22): the gateway's AccountStateGuard
        // reads the role from the access token, not from this table. Without
        // closing every session a demoted ADMIN keeps ROLE_ADMIN on every
        // request for up to a full access-ttl (10 min) after the demotion is
        // already committed here. This also forces a fresh login, so the next
        // token issued carries newRole instead of the stale one.
        //
        // Deferred to after commit for the same reason as deactivate(): deleting
        // it here, before newRole is durable, leaves a window where a concurrent
        // login reads the still-committed old role and issues a fresh session
        // that this call never sees.
        deleteSessionAfterCommit(targetId);
        agentTokens.revokeAllForUser(targetId, AgentTokenRevoker.Reason.ROLE_CHANGED);
    }

    /**
 * Deletes all sessions once the enclosing transaction commits,
 * instead of immediately. Both {@link #deactivate} and {@link #changeRole}
 * change the row that {@code AccountStateGuard} would otherwise still read
 * as authoritative if a login raced in before the commit; running the
 * deletion after commit means every session in existence once this returns
 * reflects the new state, not the one being replaced.
 *
 * @param targetId the id of the account whose session is deleted
 */
    private void deleteSessionAfterCommit(UUID targetId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            ephemeral.deleteSession(targetId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                ephemeral.deleteSession(targetId);
            }
        });
    }

    /**
     * Accepts a terms version: the gate, a non-blocking notice turning into a
     * re-acceptance, or any time from the profile (DEC-T01). The version must
     * be ACTIVE or SCHEDULED; a DRAFT/RETIRED or unknown version is rejected
     * with the same 404 (anti-enumeration, AGENTS.md #5), never revealing
     * that a draft code exists. Accepting a SCHEDULED version early is
     * recorded separately as a pre-acceptance (see {@link User#preAcceptTerms})
     * so it never overwrites the user's acceptance of the version actually in
     * effect - the gate would otherwise wrongly block them until the new
     * version goes live.
     *
     * @param userId the user accepting
     * @param versionCode the version being accepted
     * @throws ApiException 404 if the version is not ACTIVE or SCHEDULED
     */
    @Transactional
    public void acceptTerms(UUID userId, String versionCode) {
        TermsVersion live = termsVersions.requirePublicByVersionCode(versionCode);
        User u = find(userId);
        if (live.getStatus() == TermsVersionStatus.SCHEDULED) {
            u.preAcceptTerms(live.getVersionCode());
        } else {
            u.acceptTerms(live.getVersionCode());
        }
        repo.save(u);
        termsLog.accepted(userId, live.getVersionCode(), live.getStatus() == TermsVersionStatus.SCHEDULED);
    }

    /**
     * Records that the caller was shown the non-blocking notice for a version:
     * the current ACTIVE one (DEC-T15, scenario 4a) when {@code versionCode} is
     * {@code null}, or the given one - normally the upcoming SCHEDULED version,
     * so its own "there's a new version coming" notice stops nagging once seen.
     * An "entendido" either way, not a formal acceptance, so no event is logged.
     * A DRAFT/RETIRED or unknown {@code versionCode} gets the same 404
     * (anti-enumeration, AGENTS.md #5).
     *
     * @param userId the user who saw the notice
     * @param versionCode the version whose notice was seen, or {@code null} for the ACTIVE one
     * @throws ApiException 404 if {@code versionCode} is not ACTIVE or SCHEDULED
     */
    @Transactional
    public void dismissTermsNotice(UUID userId, String versionCode) {
        String seen = versionCode != null
                ? termsVersions.requirePublicByVersionCode(versionCode).getVersionCode()
                : termsVersions.getActiveVersion().orElseThrow(ApiException::termsVersionNotFound).getVersionCode();
        find(userId).markTermsNoticeSeen(seen);
    }

    /**
     * Acknowledges the cancellation notice the caller was handed by {@code GET /me}
     * (DEC-T24). Idempotent and keyed on the account's own pending marker: a code
     * that is not the pending one is a no-op, so a stale acknowledgement cannot
     * swallow a newer cancellation and a client cannot pre-dismiss a future one.
     * No lookup against {@code termsVersions}: the version is back to DRAFT by
     * now, so it would fail the anti-enumeration checks of the public endpoints.
     *
     * @param userId the user who saw the notice
     * @param versionCode the cancelled version the notice was shown for
     * @throws ApiException 400 if {@code versionCode} is blank or wider than its column
     */
    @Transactional
    public void dismissCancelledNotice(UUID userId, String versionCode) {
        if (versionCode == null || versionCode.isBlank() || versionCode.length() > MAX_VERSION_CODE_LENGTH) {
            throw ApiException.validation("versionCode is required and must be at most "
                    + MAX_VERSION_CODE_LENGTH + " characters");
        }
        find(userId).clearCancelledTermsNoticeIfMatches(versionCode);
    }

    /**
     * Voluntarily withdraws the caller's acceptance (DEC-T10): clears it,
     * logs a REVOKED event, and ends the session immediately so the next
     * request falls into the TERMS gate (same loop as a forced rejection).
     * Also clears any pending pre-acceptance of an upcoming SCHEDULED version
     * ({@link User#revokeTerms}), logging its own REVOKED event, so a later
     * promotion never restores what was just revoked. A caller with only a
     * pre-acceptance and no real acceptance can revoke too; the session is
     * only ended when a real acceptance existed, since the gate never let
     * one through otherwise.
     *
     * @param userId the user revoking
     * @throws ApiException 400 if there is nothing accepted or pre-accepted to revoke
     */
    @Transactional
    public void revokeTerms(UUID userId) {
        User u = find(userId);
        String previousAccepted = u.getAcceptedTermsVersion();
        String previousPreAccepted = u.getPreAcceptedTermsVersion();
        if (previousAccepted == null && previousPreAccepted == null) {
            throw ApiException.validation("There is no accepted terms version to revoke.");
        }
        u.revokeTerms();
        repo.save(u);
        if (previousAccepted != null) {
            termsLog.revoked(userId, previousAccepted);
            deleteSessionAfterCommit(userId);
        }
        if (previousPreAccepted != null) {
            termsLog.revoked(userId, previousPreAccepted);
        }
    }

    /**
     * Withdraws an early acceptance of a still-SCHEDULED version (DEC-T01).
     * Unlike {@link #revokeTerms}, this never touches the real acceptance of
     * the currently ACTIVE version, so the gate is never affected and the
     * session keeps going - there is nothing to re-check right away. Logs a
     * REVOKED event only when the pre-accepted version is still SCHEDULED:
     * one that was cancelled or deleted never became an acceptance in the
     * first place, so there is nothing real to revoke.
     *
     * @param userId the user withdrawing
     * @throws ApiException 400 if there is no pending pre-acceptance to withdraw
     */
    @Transactional
    public void withdrawPreAcceptance(UUID userId) {
        User u = find(userId);
        String previous = u.getPreAcceptedTermsVersion();
        if (previous == null) {
            throw ApiException.validation("There is no pre-accepted terms version to withdraw.");
        }
        u.withdrawPreAcceptance();
        repo.save(u);
        boolean stillScheduled = termsVersions.getScheduledVersion()
                .map(TermsVersion::getVersionCode).filter(previous::equals).isPresent();
        if (stillScheduled) {
            termsLog.earlyWithdrawn(userId, previous);
        }
    }

    /**
     * Records that the caller declined the terms at the gate. Declining is ending the session on the
     * client; this only leaves the trace, so admins can tell who said no.
     *
     * @param userId the user who declined
     */
    @Transactional
    public void rejectTerms(UUID userId) {
        String asked = termsVersions.getActiveVersion().map(TermsVersion::getVersionCode).orElse(null);
        // Someone who already accepted what is being asked is not at the gate: nothing to decline.
        boolean alreadyAccepted = asked != null && repo.findById(userId)
                .map(u -> asked.equals(u.getAcceptedTermsVersion())).orElse(false);
        if (!alreadyAccepted) {
            termsLog.rejected(userId, asked);
        }
    }

    /**
     * The caller's own ACCEPTED/REVOKED/CANCELLED history, newest first (DEC-T13/T14).
     *
     * @param userId the user whose history is read
     * @param pageable paging parameters
     * @return the requested page of that user's events
     */
    @Transactional(readOnly = true)
    public Page<TermsAcceptance> myTermsHistory(UUID userId, Pageable pageable) {
        return termsLog.history(userId, pageable);
    }

    /**
     * RF-ROL-03 - manual registration, for ADMIN only; see the DTO.
     *
     * @param actorId    the id of the operator creating the account
     * @param firstNames the account holder's first names
     * @param lastNames  the account holder's last names
     * @param email      the account email
     * @param password   the account password
     * @return the id of the created account
     */
    @Transactional
    public UUID create(UUID actorId, String firstNames, String lastNames, String email, String password) {
        return create(actorId, firstNames, lastNames, email, password, find(actorId).getOrganizationId());
    }

    /** Creates an administrator within the trusted organization context.
     * @param actorId person creating the account
     * @param firstNames account first names
     * @param lastNames account last names
     * @param email normalized account email
     * @param password account password
     * @param organizationId trusted organization scope
     * @return the new account identifier
     */
    @Transactional
    public UUID create(UUID actorId, String firstNames, String lastNames, String email, String password,
                       UUID organizationId) {
        PasswordPolicy.validate(password);
        String normalized = email.toLowerCase(Locale.ROOT);
        findInOrganization(organizationId, actorId);
        if (organizationId != null) {
            institutionalEmailPolicy.validate(normalized, organizationId);
        }
        if (repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, normalized).isPresent()
                || repo.findByOrganizationIdAndSecondaryEmailAndDeletedAtIsNull(organizationId, normalized).isPresent()) {
            throw ApiException.duplicateEmail();
        }

        String currentTermsVersion = termsVersions.getActiveVersion()
                .map(TermsVersion::getVersionCode).orElse(null);
        User u = User.createAdminForOrganization(organizationId, firstNames, lastNames, normalized,
                encoder.encode(password), currentTermsVersion);
        if (organizationId == null) {
            u.resolveOnboardingNotApplicable();
        }
        emailScopeGuard.assertAvailable(organizationId, normalized, u.getId());
        repo.saveAndFlush(u);
        initialPacks.forNewAccount(u.getId(), u.getOrganizationId(), u.getRole());

        events.publish(topics.identityAuditEvents(), u.getId().toString(), "ACCOUNT_CREATED_BY_ADMIN", 1,
                USER_AGGREGATE, u.getId(),
                new AccountCreatedByAdminPayload(u.getId().toString(), normalized, Role.ADMIN.name(),
                        actorId.toString()));

        return u.getId();
    }

    private User find(UUID id) {
        return repo.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
    }

    private User findInOrganization(UUID organizationId, UUID id) {
        return repo.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, id)
                .orElseThrow(ApiException::routeNotFound);
    }
}

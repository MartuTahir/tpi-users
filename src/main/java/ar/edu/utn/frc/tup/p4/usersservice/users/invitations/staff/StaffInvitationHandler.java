package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitationPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAcceptanceRecorder;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.time.Duration;

/** Defines StaffInvitationHandler for staff invitations. */
// The constructor documents one @param per dependency, which exceeds PMD's 6-line CommentSize cap.
@Service
@SuppressWarnings({"PMD.GodClass", "PMD.CommentSize"})
public class StaffInvitationHandler {
    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(StaffInvitationHandler.class);
    /** Window for peek, verification, and resend attempt limits. */
    private static final Duration PEEK_RATE_WINDOW = Duration.ofMinutes(15);
    /** Window for registration attempt limits. */
    private static final Duration REGISTER_RATE_WINDOW = Duration.ofHours(1);
    /** Maximum peek attempts per window. */
    private static final int PEEK_RATE_LIMIT = 120;
    /** Maximum registration attempts per window. */
    private static final int REGISTER_RATE_LIMIT = 10;
    /** Maximum verification attempts per window. */
    private static final int VERIFY_RATE_LIMIT = 10;
    /** Maximum resend attempts per window. */
    private static final int RESEND_RATE_LIMIT = 3;
    /** Maximum photo uploads per window and token. */
    private static final int AVATAR_RATE_LIMIT = 10;
    /** Window for photo upload limits. */
    private static final Duration AVATAR_RATE_WINDOW = Duration.ofHours(1);
    /** Stores the tokens value. */
    private final StaffInvitationTokenService tokens;
    /** Stores the users value. */
    private final UserRepository users;
    /** Stores the emailPolicy value. */
    private final InstitutionalEmailPolicy emailPolicy;
    /** Stores the encoder value. */
    private final PasswordEncoder encoder;
    /** Stores the mails value. */
    private final NotificationEventPublisher mails;

    /** Reads the live ACTIVE terms version, never a fixed property (DEC-T01/T05). */
    private final TermsVersionService termsVersions;
    /** Logs the acceptance the new account signs up with (DEC-T13). */
    private final TermsAcceptanceRecorder termsLog;
    /** Publishes the directory copy of an account that just became ACTIVE. */
    private final UserUpsertedPublisher userUpserted;
    /** Presigned photo uploads and their promotion to the final key. */
    private final AvatarService avatars;

    /** Serializes platform/organization primary-email claims. */
    @Autowired
    private UserEmailScopeGuard emailScopeGuard;

    /** Gives a new account the pack of its role. */
    @Autowired
    private InitialPackAssignment initialPacks;
    /** Maps the unique platform onboarding invitation to its organization. */
    @Autowired
    private OrganizationRepository organizations;
    /** Revalidates the inviter's authority when a queued initial invitation is redeemed. */
    @Autowired
    private EffectivePermissionService effectivePermissions;
    /** Packs a platform operator picked when inviting a platform account. */
    @Autowired
    private StaffInvitationPackRepository invitationPacks;
    /** Applies those packs with the same escalation rules as a manual assignment. */
    @Autowired
    private PermissionAdministration administration;

    /**
     * @param userRepository user accounts
     * @param institutionalEmailPolicy institutional address validation
     * @param passwordEncoder password hashing
     * @param invitationTokenService token and OTP operations
     * @param notificationPublisher notification outbox writer
     * @param termsVersionService reads the current ACTIVE terms version
     * @param termsAcceptanceRecorder logs the acceptance a new account signs up with
     * @param userUpsertedPublisher publishes the directory copy of an account that became ACTIVE
     * @param avatarService presigned photo uploads and promotion
     */
    public StaffInvitationHandler(StaffInvitationTokenService invitationTokenService,
                                  UserRepository userRepository,
                                  InstitutionalEmailPolicy institutionalEmailPolicy,
                                  PasswordEncoder passwordEncoder,
                                  NotificationEventPublisher notificationPublisher,
                                  TermsVersionService termsVersionService,
                                  TermsAcceptanceRecorder termsAcceptanceRecorder,
                                  UserUpsertedPublisher userUpsertedPublisher,
                                  AvatarService avatarService) {
        this.tokens = invitationTokenService;
        this.users = userRepository;
        this.emailPolicy = institutionalEmailPolicy;
        this.encoder = passwordEncoder;
        this.mails = notificationPublisher;
        this.termsVersions = termsVersionService;
        this.termsLog = termsAcceptanceRecorder;
        this.userUpserted = userUpsertedPublisher;
        this.avatars = avatarService;
    }

    /**
     * Performs the peek operation.
     * This implementation preserves the contract for subclasses.
     * @param rawToken the rawToken value
     * @return the operation result
     */
    @Transactional
    public StaffInvitationPeekResponse peek(String rawToken) {
        return peek(rawToken, null);
    }

    /**
     * Reads a staff invitation only under the selected organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param rawToken the plaintext token from the invitation link.
     * @return the public invitation details.
     */
    @Transactional
    public StaffInvitationPeekResponse peek(String rawToken, UUID organizationId) {
        tokens.enforceRateLimit("peek", rawToken, PEEK_RATE_WINDOW, PEEK_RATE_LIMIT, organizationId);
        StaffInvitation invitation = organizationId == null ? tokens.peek(rawToken) : tokens.peek(rawToken, organizationId);
        requireScope(invitation, organizationId);
        Optional<User> existing = findExisting(invitation.getOrganizationId(), invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE).isPresent()) {
            return new StaffInvitationPeekResponse(invitation.getRole(), "sign_in", invitation.getExpiresAt(),
                    invitation.getEmail());
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.DEACTIVATED
                || user.getAccountStatus() == AccountStatus.SUSPENDED).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        return new StaffInvitationPeekResponse(invitation.getRole(), "register", invitation.getExpiresAt(),
                invitation.getEmail());
    }

    /**
     * Performs the register operation.
     * This implementation preserves the contract for subclasses.
     * @param request the request value
     * @return the operation result
     */
    @Transactional
    public StaffInvitationStepResponse register(StaffInvitationRegisterRequest request) {
        return register(request, null);
    }

    /**
     * Registers a staff invite only in the selected organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param request the request data to process.
     * @return the next invitation step.
     */
    @Transactional
    public StaffInvitationStepResponse register(StaffInvitationRegisterRequest request, UUID organizationId) {
        tokens.enforceRateLimit("register", request.token(), REGISTER_RATE_WINDOW, REGISTER_RATE_LIMIT, organizationId);
        StaffInvitation invitation = organizationId == null
                ? tokens.peek(request.token()) : tokens.peek(request.token(), organizationId);
        requireScope(invitation, organizationId);
        Optional<User> existing = findExisting(invitation.getOrganizationId(), invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE).isPresent()) {
            return new StaffInvitationStepResponse("sign_in");
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.DEACTIVATED
                || user.getAccountStatus() == AccountStatus.SUSPENDED).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        // A platform account may use any address, as it did when operators created it directly.
        if (invitation.getOrganizationId() != null) {
            emailPolicy.validate(invitation.getEmail(), invitation.getOrganizationId());
        }
        // DEC-T01/T05: read from the live ACTIVE row, never a fixed property.
        String currentTermsVersion = termsVersions.getActiveVersion()
                .map(TermsVersion::getVersionCode).orElse(null);
        if (!java.util.Objects.equals(currentTermsVersion, request.termsVersion())) {
            throw ApiException.termsVersionOutdated(
                    "La versión de los términos ya no está vigente.", currentTermsVersion);
        }
        if (!request.password().equals(request.passwordConfirmation())) {
            throw ApiException.passwordMismatch("The password confirmation does not match.");
        }
        PasswordPolicy.validate(request.password());
        // Checked now, as the student registration does, so a bad photo is reported on the form
        // and not after the mailbox code. It also refuses a key of another invitation.
        if (StringUtils.hasText(request.avatarKey())) {
            avatars.checkInvitationUpload(tokenHash(request.token()), request.avatarKey());
        }
        String passwordHash = encoder.encode(request.password());
        UUID existingUserId = existing.map(User::getId).orElse(null);
        StaffInvitationTokenService.Challenge challenge = organizationId == null
                ? tokens.stageRegistration(request.token(), request, passwordHash, existingUserId)
                : tokens.stageRegistration(request.token(), request, passwordHash, existingUserId, organizationId);
        queueOtp(challenge.invitation(), challenge.code(), request.firstNames());
        return new StaffInvitationStepResponse("verify_email");
    }

    /**
     * Performs the verifyOtp operation.
     * This implementation preserves the contract for subclasses.
     * @param token the token value
     * @param code the code value
     * @return the activated account, or {@code null} when it was already active
     */
    @Transactional
    public UUID verifyOtp(String token, String code) {
        return verifyOtp(token, code, null);
    }

    /**
     * Verifies a staff invitation OTP only in the selected organization.
     * @param code the verification code supplied by the account holder.
     * @param organizationId the organization identifier that scopes the operation.
     * @param token the token presented by the caller.
     * @return the identifier of the registered account.
     */
    @Transactional
    public UUID verifyOtp(String token, String code, UUID organizationId) {
        tokens.enforceRateLimit("verify-otp", token, PEEK_RATE_WINDOW, VERIFY_RATE_LIMIT, organizationId);
        StaffInvitation pending = organizationId == null
                ? tokens.peek(token) : tokens.peek(token, organizationId);
        requireScope(pending, organizationId);
        if (pending.getOrganizationId() != null) {
            emailPolicy.validate(pending.getEmail(), pending.getOrganizationId());
        }
        StaffInvitation invitation = organizationId == null
                ? tokens.consumeAfterOtp(token, code) : tokens.consumeAfterOtp(token, code, organizationId);
        StaffInvitationTokenService.StageRegistration stage = tokens.consumeRegistration(invitation.getId());
        Optional<User> existing = findExisting(invitation.getOrganizationId(), invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.isPresent()) {
            User user = existing.get();
            if (user.getAccountStatus() == AccountStatus.ACTIVE) {
                return null;
            }
            if (user.getAccountStatus() != AccountStatus.PENDING_EMAIL || user.isEmailVerified()) {
                throw ApiException.invalidInvitation();
            }
            user.resumeRegistration(stage.firstNames(), stage.lastNames(), null, stage.passwordHash());
            promoteAvatar(user, stage, token);
            user.changeRole(invitation.getRole());
            user.activate();
            users.saveAndFlush(user);
            assignInitialOrganizationAdmin(invitation, user);
            userUpserted.publish(user);
            return user.getId();
        }
        User created = User.createForOrganization(invitation.getOrganizationId(),
                stage.firstNames(), stage.lastNames(), invitation.getEmail(),
                stage.passwordHash(), invitation.getRole(), stage.termsVersion());
        promoteAvatar(created, stage, token);
        created.activate();
        if (invitation.getOrganizationId() == null) {
            created.resolveOnboardingNotApplicable();
        }
        emailScopeGuard.assertAvailable(created.getOrganizationId(), created.getEmail(), created.getId());
        users.saveAndFlush(created);
        // A platform account gets only what the inviter picked (assignInvitedPlatformPacks): the default
        // pack of new platform accounts must not add more than the operator chose.
        if (created.getOrganizationId() != null) {
            initialPacks.forNewAccount(created.getId(), created.getOrganizationId(), created.getRole());
        }
        assignInitialOrganizationAdmin(invitation, created);
        assignInvitedPlatformPacks(invitation, created);
        termsLog.recordSignUp(created);
        userUpserted.publish(created);
        return created.getId();
    }

    // No organization means the platform: an invitation of an organization never opens there.
    private static void requireScope(StaffInvitation invitation, UUID organizationId) {
        if (organizationId == null && invitation.getOrganizationId() != null) {
            throw ApiException.invalidInvitation();
        }
    }

    // Gives a new platform account the packs the inviter picked. The inviter's authority is checked
    // again now, and the assignment runs the same escalation rules as a manual one. If the inviter
    // lost that authority, or a pack is gone, the person is told to ask for a new invitation and the
    // transaction rolls back, so no account is created. An invitation without packs gives the
    // read-only pack whatever became of the inviter: the person was invited and that pack only reads.
    private void assignInvitedPlatformPacks(StaffInvitation invitation, User user) {
        if (invitation.getOrganizationId() != null) {
            return;
        }
        List<StaffInvitationPack> carried = invitationPacks.findByInvitationId(invitation.getId());
        if (carried.isEmpty()) {
            // Nothing was picked: the account can look at the platform but not change it.
            initialPacks.give(user.getId(), FactoryPack.PLATFORM_VIEWER);
            return;
        }
        boolean stillAuthorized = effectivePermissions.snapshot(invitation.getInviterId())
                .filter(snapshot -> snapshot.organizationId() == null)
                .filter(snapshot -> snapshot.permissions().contains(UsersPermissions.PLATFORM_ACCOUNT_WRITE)
                        && snapshot.permissions().contains(UsersPermissions.PLATFORM_ACCESS_WRITE))
                .isPresent();
        if (!stillAuthorized) {
            throw ApiException.invitationNoLongerValid();
        }
        try {
            carried.forEach(link -> administration.assignPack(invitation.getInviterId(), user.getId(), link.getPackId()));
        } catch (PermissionRuleException rule) {
            ApiException failure = ApiException.invitationNoLongerValid();
            failure.initCause(rule);
            throw failure;
        }
    }

    private void assignInitialOrganizationAdmin(StaffInvitation invitation, User user) {
        Organization organization = organizations.findByInitialAdminInvitationId(invitation.getId()).orElse(null);
        if (organization == null) {
            return;
        }
        if (!organization.getId().equals(user.getOrganizationId())) {
            throw ApiException.invalidInvitation();
        }
        boolean stillAuthorized = effectivePermissions.snapshot(invitation.getInviterId())
                .filter(snapshot -> snapshot.organizationId() == null)
                .filter(snapshot -> snapshot.permissions().contains(UsersPermissions.PLATFORM_ORGANIZATION_WRITE))
                .isPresent();
        if (!stillAuthorized) {
            throw ApiException.accessDenied();
        }
        initialPacks.give(user.getId(), FactoryPack.ORG_ADMIN, invitation.getInviterId(), organization.getId());
    }

    /**
     * Performs the resendOtp operation.
     * This implementation preserves the contract for subclasses.
     * @param rawToken the rawToken value
     */
    @Transactional
    public void resendOtp(String rawToken) {
        resendOtp(rawToken, null);
    }

    /**
     * Resends a staff invitation OTP only in the selected organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param rawToken the plaintext token from the invitation link.
     */
    @Transactional
    public void resendOtp(String rawToken, UUID organizationId) {
        tokens.enforceRateLimit("resend-otp", rawToken, PEEK_RATE_WINDOW, RESEND_RATE_LIMIT, organizationId);
        try {
            StaffInvitation invitation = organizationId == null
                    ? tokens.resend(rawToken) : tokens.resend(rawToken, organizationId);
            requireScope(invitation, organizationId);
            StaffInvitationTokenService.StageRegistration stage = tokens.peekRegistration(invitation.getId());
            queueOtp(invitation, tokens.issueOtp(invitation), stage.firstNames());
        } catch (ApiException exception) {
            if (!ErrorTypes.INVALID_INVITATION.equals(exception.getType())) {
                throw exception;
            }
        }
    }

    /**
     * Issues a presigned PUT for the photo of an invited staff member, bound to the token: only
     * that token can promote the object later.
     *
     * @param request the token, content type and size of the image
     * @return the URL to PUT to, its key and expiry
     */
    public InvitationAvatarUploadResponse avatarUpload(InvitationAvatarUploadRequest request) {
        tokens.enforceRateLimit("avatar", request.token(), AVATAR_RATE_WINDOW, AVATAR_RATE_LIMIT);
        StaffInvitation invitation = tokens.peek(request.token());
        // Only an invitation that can still register takes a photo: for an account that is
        // already active, closed or gone the object would never be promoted.
        Optional<User> existing = findExisting(invitation.getOrganizationId(), invitation.getEmail());
        if (existing.isPresent() && (existing.get().getDeletedAt() != null
                || existing.get().getAccountStatus() != AccountStatus.PENDING_EMAIL)) {
            throw ApiException.invalidInvitation();
        }
        var upload = avatars.requestInvitationUpload(tokenHash(request.token()),
                request.contentType(), request.size());
        return new InvitationAvatarUploadResponse(upload.url(), upload.key(), upload.expiresAt());
    }

    // Makes the staged photo the avatar. Best effort: the mailbox code was already accepted, so a
    // photo that is gone by now (lifecycle rule, storage error) must not cost the person the
    // account. They can add it later from the profile.
    private void promoteAvatar(User user, StaffInvitationTokenService.StageRegistration stage, String token) {
        if (!StringUtils.hasText(stage.avatarKey())) {
            return;
        }
        try {
            user.changeAvatar(avatars.promoteInvitation(tokenHash(token), stage.avatarKey(), user.getId()));
        } catch (ApiException failure) {
            LOG.warn("Staff registration kept without its photo: {}", failure.getCode());
        }
    }

    private static String tokenHash(String token) {
        return TokenHashing.sha256Base64Url(token);
    }

    private void queueOtp(StaffInvitation invitation, String code, String firstNames) {
        mails.send(EmailType.TWO_FACTOR_CODE, "staff-invitation", invitation.getId(),
                invitation.getOrganizationId(), invitation.getEmail(),
                Map.of("firstNames", firstNames, "code", code));
    }

    private Optional<User> findExisting(UUID organizationId, String email) {
        return users.findByOrganizationIdAndEmailIn(organizationId, List.of(email)).stream()
                .max(java.util.Comparator.comparing(User::getCreatedAt));
    }
}

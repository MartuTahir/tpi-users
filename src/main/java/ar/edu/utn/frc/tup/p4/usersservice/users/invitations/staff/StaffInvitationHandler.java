package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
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
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAcceptanceRecorder;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.time.Duration;

/** Defines StaffInvitationHandler for staff invitations. */
// The constructor documents one @param per dependency, which exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Service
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
    /** Stores the properties value. */
    private final StaffInvitationProperties properties;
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

    /**
     * @param userRepository user accounts
     * @param institutionalEmailPolicy institutional address validation
     * @param invitationProperties role policy settings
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
                                  StaffInvitationProperties invitationProperties,
                                  PasswordEncoder passwordEncoder,
                                  NotificationEventPublisher notificationPublisher,
                                  TermsVersionService termsVersionService,
                                  TermsAcceptanceRecorder termsAcceptanceRecorder,
                                  UserUpsertedPublisher userUpsertedPublisher,
                                  AvatarService avatarService) {
        this.tokens = invitationTokenService;
        this.users = userRepository;
        this.emailPolicy = institutionalEmailPolicy;
        this.properties = invitationProperties;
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
        tokens.enforceRateLimit("peek", rawToken, PEEK_RATE_WINDOW, PEEK_RATE_LIMIT);
        StaffInvitation invitation = tokens.peek(rawToken);
        Optional<User> existing = findExisting(invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE).isPresent()) {
            return new StaffInvitationPeekResponse(invitation.getRole(), "sign_in", invitation.getExpiresAt(),
                    invitation.getEmail());
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.DEACTIVATED).isPresent()) {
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
        tokens.enforceRateLimit("register", request.token(), REGISTER_RATE_WINDOW, REGISTER_RATE_LIMIT);
        StaffInvitation invitation = tokens.peek(request.token());
        Optional<User> existing = findExisting(invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE).isPresent()) {
            return new StaffInvitationStepResponse("sign_in");
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.DEACTIVATED).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (properties.institutionalEmailRequired(invitation.getRole())) {
            emailPolicy.validate(invitation.getEmail());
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
        StaffInvitationTokenService.Challenge challenge = tokens.stageRegistration(request.token(), request,
                passwordHash, existingUserId);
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
        tokens.enforceRateLimit("verify-otp", token, PEEK_RATE_WINDOW, VERIFY_RATE_LIMIT);
        StaffInvitation invitation = tokens.consumeAfterOtp(token, code);
        StaffInvitationTokenService.StageRegistration stage = tokens.consumeRegistration(invitation.getId());
        Optional<User> existing = findExisting(invitation.getEmail());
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
            userUpserted.publish(user);
            return user.getId();
        }
        User created = User.create(stage.firstNames(), stage.lastNames(), invitation.getEmail(),
                stage.passwordHash(), invitation.getRole(), stage.termsVersion());
        promoteAvatar(created, stage, token);
        created.activate();
        users.saveAndFlush(created);
        termsLog.recordSignUp(created);
        userUpserted.publish(created);
        return created.getId();
    }

    /**
     * Performs the resendOtp operation.
     * This implementation preserves the contract for subclasses.
     * @param rawToken the rawToken value
     */
    @Transactional
    public void resendOtp(String rawToken) {
        tokens.enforceRateLimit("resend-otp", rawToken, PEEK_RATE_WINDOW, RESEND_RATE_LIMIT);
        try {
            StaffInvitation invitation = tokens.resend(rawToken);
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
        Optional<User> existing = findExisting(invitation.getEmail());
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
        mails.send(EmailType.TWO_FACTOR_CODE, "staff-invitation", invitation.getId(), invitation.getEmail(),
                Map.of("firstNames", firstNames, "code", code));
    }

    private Optional<User> findExisting(String email) {
        return users.findByEmailIn(java.util.List.of(email)).stream()
                .max(java.util.Comparator.comparing(User::getCreatedAt));
    }
}

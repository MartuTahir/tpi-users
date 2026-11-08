package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationProgressPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationRegisterResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationResendOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RetiredLegajos;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAcceptanceRecorder;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The public invitation endpoints that prepare an account: peek, register,
 * avatar upload, verify-otp and resend-otp. It re-classifies the account when
 * the link is opened (contract rule 3), so the form, the photo and the next
 * step never come from a stale snapshot.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveParameterList", "PMD.GodClass"})
@Service
public class InvitationFlowService implements InvitationPurposeHandler {

    /** Where the student stands after register or resend-otp. */
    private static final String STATUS_OTP_SENT = "OTP_SENT";

    /** The registration is complete: the next screen asks for the course code. */
    private static final String STATUS_READY_FOR_CODE = "READY_FOR_CODE";

    /** The front should open the registration form. */
    private static final String STEP_REGISTER = "REGISTER";

    /** The front should open the 6-digit code screen. */
    private static final String STEP_OTP = "OTP";

    /** The front should open the course-code screen. */
    private static final String STEP_REDEEM = "REDEEM";

    /** E3 type on users.events. */
    private static final String PROGRESS_EVENT_TYPE = "COHORT_INVITATION_PROGRESS";

    /** Version fixed by the shared contract. */
    private static final int EVENT_VERSION = 1;

    /** Outbox aggregate of E3. */
    private static final String COHORT_AGGREGATE = "course-cohort";

    /** Key prefix of the 6-digit code, namespaced by the token hash. */
    private static final String OTP_PREFIX = "invit:otp:";

    /** Token state and counters in Redis. */
    private final InvitationTokenService tokens;

    /** Account rows, deactivated ones included for re-classification. */
    private final UserRepository repo;

    /** Newest-row rule of the classification table. */
    private final InvitationClassifier classifier;

    /** Rate limits and OTP code storage, the permitted Redis boundary. */
    private final EphemeralTokenService ephemeral;

    /** BCrypt for the initial password. */
    private final PasswordEncoder encoder;

    /** Institutional-domain policy of self-registration. */
    private final InstitutionalEmailPolicy institutionalEmail;

    /** Presigned uploads and avatar promotion. */
    private final AvatarService avatars;

    /** Queues the 6-digit code mail. */
    private final NotificationEventPublisher mails;

    /** Writes E3 REGISTERED to the outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /** Invitation settings: rate budgets. */
    private final InvitationProperties properties;

    /** OTP lifetime. */
    private final OtpProperties otpProperties;

    /** Reads the current ACTIVE terms version (DEC-T01/T05: versionable, not a fixed property). */
    private final TermsVersionService termsVersions;

    /** Serializes platform/organization primary-email claims. */
    @Autowired
    private UserEmailScopeGuard emailScopeGuard;

    /** Gives a new account the pack of its role. */
    @Autowired
    private InitialPackAssignment initialPacks;

    /** Logs the acceptance the new account signs up with (DEC-T13). */
    private final TermsAcceptanceRecorder termsLog;

    /** Student numbers retired by erasures. */
    private final RetiredLegajos retiredLegajos;

    /** This implementation preserves the purpose contract for subclasses. */
    @Override
    public InvitationPurpose purpose() {
        return InvitationPurpose.COHORT;
    }

    /**
     * @param invitationTokenService token state in Redis
     * @param userRepository account rows
     * @param invitationClassifier newest-row classification
     * @param ephemeralTokenService rate limits and OTP storage
     * @param passwordEncoder BCrypt for the initial password
     * @param institutionalEmailPolicy institutional-domain policy
     * @param avatarService presigned uploads and promotion
     * @param notificationEventPublisher queues the code mail
     * @param accountEventPublisher writes E3 to the outbox
     * @param kafkaTopics topic catalogue
     * @param invitationProperties rate budgets
     * @param otpConfig OTP lifetime
     * @param termsVersionService reads the current ACTIVE terms version
     * @param termsAcceptanceRecorder logs the acceptance a new account signs up with
     * @param retiredLegajoCheck rejects a student number retired by an erasure
     */
    public InvitationFlowService(InvitationTokenService invitationTokenService,
                                 UserRepository userRepository,
                                 InvitationClassifier invitationClassifier,
                                 EphemeralTokenService ephemeralTokenService,
                                 PasswordEncoder passwordEncoder,
                                 InstitutionalEmailPolicy institutionalEmailPolicy,
                                 AvatarService avatarService,
                                 NotificationEventPublisher notificationEventPublisher,
                                 AccountEventPublisher accountEventPublisher,
                                 KafkaTopicsProperties kafkaTopics,
                                 InvitationProperties invitationProperties,
                                 OtpProperties otpConfig,
                                 TermsVersionService termsVersionService,
                                 TermsAcceptanceRecorder termsAcceptanceRecorder,
                                 RetiredLegajos retiredLegajoCheck) {
        this.retiredLegajos = retiredLegajoCheck;
        this.tokens = invitationTokenService;
        this.repo = userRepository;
        this.classifier = invitationClassifier;
        this.ephemeral = ephemeralTokenService;
        this.encoder = passwordEncoder;
        this.institutionalEmail = institutionalEmailPolicy;
        this.avatars = avatarService;
        this.mails = notificationEventPublisher;
        this.events = accountEventPublisher;
        this.topics = kafkaTopics;
        this.properties = invitationProperties;
        this.otpProperties = otpConfig;
        this.termsVersions = termsVersionService;
        this.termsLog = termsAcceptanceRecorder;
    }

    /**
 * Reads a link without consuming it, so opening the page (or a mail
 * scanner visiting it) does not burn the invitation. The account is
 * re-classified: the answer is a photo of the present, not of the batch.
 *
 * @param token the plaintext token from the link
 * @return what the page must show and which screen comes next
 */
    public InvitationPeekResponse peek(String token) {
        return peek(token, null);
    }

    /**
 * Reads an invitation only under the organization selected by its slug.
 * @param organizationId the organization identifier that scopes the operation.
 * @param token the token presented by the caller.
 * @return the invitation preview when the token belongs to the organization
 */
    public InvitationPeekResponse peek(String token, UUID organizationId) {
        rateLimit("invitation-peek", token,
                properties.rate().peekWindow(), properties.rate().peekMax(), organizationId);
        InvitationTokenState state = stateFor(token, organizationId);
        User account = newestAccount(organizationId, state.email());
        if (account == null) {
            return peek(state, InvitationKind.NEW, STEP_REGISTER);
        }
        if (InvitationClassifier.isDeactivated(account) || account.getRole() != Role.STUDENT) {
            // A closed account is never invited back and never re-created.
            throw ApiException.invalidInvitation();
        }
        return switch (account.getAccountStatus()) {
            case ACTIVE -> peek(state, InvitationKind.EXISTING, STEP_REDEEM);
            case PENDING_EMAIL -> peek(state, InvitationKind.RESUME, STEP_OTP);
            case PENDING_COURSE -> peek(state, InvitationKind.RESUME, STEP_REDEEM);
            case SUSPENDED -> throw ApiException.invalidInvitation();
            // Unreachable: newestAccount resolves the newest row and the guard
            // above catches DEACTIVATED; kept so the switch stays exhaustive.
            case DEACTIVATED -> throw ApiException.invalidInvitation();
        };
    }

    /**
 * Registers an invited student or resumes a {@code PENDING_EMAIL} one.
 * {@code ACTIVE} and {@code PENDING_COURSE} accounts only get
 * {@code READY_FOR_CODE}: the token proves the mailbox, not the need to
 * write again. A new code is generated and mailed for the two writes.
 *
 * @param request the registration form, bound to the invitation token
 * @return OTP_SENT, or READY_FOR_CODE when no write was needed
 */
    @Transactional
    public InvitationRegisterResponse register(InvitationRegisterRequest request) {
        return register(request, null);
    }

    /**
     * Registers an invited account within the organization selected by its slug.
     * @param organizationId the organization identifier that scopes the operation.
     * @param request the request data to process.
     * @return the invitation registration status.
 */
    @Transactional
    public InvitationRegisterResponse register(InvitationRegisterRequest request, UUID organizationId) {
        rateLimit("invitation-register", request.token(),
                properties.rate().registerWindow(), properties.rate().registerMax(), organizationId);
        InvitationTokenState state = stateFor(request.token(), organizationId);
        String tokenHash = TokenHashing.sha256Base64Url(request.token());
        User account = newestAccount(organizationId, state.email());
        if (account == null) {
            createNew(state, request, tokenHash);
            return new InvitationRegisterResponse(STATUS_OTP_SENT);
        }
        if (InvitationClassifier.isDeactivated(account) || account.getRole() != Role.STUDENT) {
            throw ApiException.invalidInvitation();
        }
        return switch (account.getAccountStatus()) {
            case PENDING_EMAIL -> {
                resumePendingEmail(account, request, tokenHash, organizationId);
                yield new InvitationRegisterResponse(STATUS_OTP_SENT);
            }
            case ACTIVE, PENDING_COURSE -> new InvitationRegisterResponse(STATUS_READY_FOR_CODE);
            case SUSPENDED -> throw ApiException.invalidInvitation();
            // Unreachable: newestAccount resolves the newest row and the guard
            // above catches DEACTIVATED; kept so the switch stays exhaustive.
            case DEACTIVATED -> throw ApiException.invalidInvitation();
        };
    }

    /**
 * Verifies the 6-digit code and moves the account to
 * {@code PENDING_COURSE}, ready for the course-code screen. The invitation
 * token is NOT consumed: it is still needed to redeem the link.
 *
 * @param request the token and the code received by e-mail
 * @return READY_FOR_CODE
 */
    @Transactional
    public InvitationRegisterResponse verifyOtp(InvitationVerifyOtpRequest request) {
        return verifyOtp(request, null);
    }

    /**
     * Verifies an invitation code in the organization selected by its slug.
     * @param organizationId the organization identifier that scopes the operation.
     * @param request the request data to process.
     * @return the invitation registration status.
 */
    @Transactional
    public InvitationRegisterResponse verifyOtp(InvitationVerifyOtpRequest request, UUID organizationId) {
        rateLimit("invitation-verify-otp", request.token(),
                properties.rate().verifyOtpWindow(), properties.rate().verifyOtpMax(), organizationId);
        InvitationTokenState state = stateFor(request.token(), organizationId);
        User account = newestAccount(organizationId, state.email());
        if (account == null || InvitationClassifier.isDeactivated(account)
                || account.getRole() != Role.STUDENT) {
            throw ApiException.invalidInvitation();
        }
        if (account.getAccountStatus() != AccountStatus.PENDING_EMAIL) {
            // Already verified or active: nothing to consume, the student can
            // continue with the code screen.
            return new InvitationRegisterResponse(STATUS_READY_FOR_CODE);
        }
        ephemeral.verifyOneTimeCode(otpKey(request.token(), organizationId), request.code());
        account.activate();
        repo.save(account);
        events.publish(topics.usersEvents(), state.courseCohortId().toString(), PROGRESS_EVENT_TYPE,
                EVENT_VERSION, new AccountEventPublisher.EventSource(COHORT_AGGREGATE,
                        state.courseCohortId(), state.organizationId()),
                new CohortInvitationProgressPayload(state.rosterEntryId(), state.courseCohortId(),
                        "REGISTERED", account.getId(), Instant.now()));
        return new InvitationRegisterResponse(STATUS_READY_FOR_CODE);
    }

    /**
 * Sends a fresh 6-digit code to a registration that stopped in
 * {@code PENDING_EMAIL}. The attempt budget of the code is not reset
 * (the OTP engine guarantees it).
 *
 * @param request the token of a pending registration
 * @return OTP_SENT
 */
    @Transactional
    public InvitationRegisterResponse resendOtp(InvitationResendOtpRequest request) {
        return resendOtp(request, null);
    }

    /**
     * Resends an invitation code in the organization selected by its slug.
     * @param organizationId the organization identifier that scopes the operation.
     * @param request the request data to process.
     * @return the invitation registration status.
 */
    @Transactional
    public InvitationRegisterResponse resendOtp(InvitationResendOtpRequest request, UUID organizationId) {
        rateLimit("invitation-otp", request.token(),
                properties.rate().resendOtpWindow(), properties.rate().resendOtpMax(), organizationId);
        InvitationTokenState state = stateFor(request.token(), organizationId);
        User account = newestAccount(organizationId, state.email());
        if (account == null || InvitationClassifier.isDeactivated(account)
                || account.getRole() != Role.STUDENT
                || account.getAccountStatus() != AccountStatus.PENDING_EMAIL) {
            throw ApiException.invalidInvitation();
        }
        sendOtp(account, TokenHashing.sha256Base64Url(request.token()), organizationId);
        return new InvitationRegisterResponse(STATUS_OTP_SENT);
    }

    /**
 * Issues a presigned PUT for the photo of an invited student, bound to the
 * token: only that token can promote the object later.
 *
 * @param request the token, content type and size of the image
 * @return the URL to PUT to, its key and expiry
 */
    public InvitationAvatarUploadResponse avatarUpload(InvitationAvatarUploadRequest request) {
        return avatarUpload(request, null);
    }

    /**
 * Issues a token-bound upload URL in the selected organization.
 * @param organizationId the organization identifier that scopes the operation.
 * @param request the request data to process.
 * @return a presigned upload URL bound to the invitation token
 */
    public InvitationAvatarUploadResponse avatarUpload(InvitationAvatarUploadRequest request, UUID organizationId) {
        rateLimit("invitation-avatar", request.token(),
                properties.rate().avatarWindow(), properties.rate().avatarMax(), organizationId);
        stateFor(request.token(), organizationId);
        var upload = avatars.requestInvitationUpload(TokenHashing.sha256Base64Url(request.token()),
                request.contentType(), request.size());
        return new InvitationAvatarUploadResponse(upload.url(), upload.key(), upload.expiresAt());
    }

    private void createNew(InvitationTokenState state, InvitationRegisterRequest request, String tokenHash) {
        institutionalEmail.validate(state.email(), state.organizationId());
        requireCurrentTerms(request.termsVersion());
        PasswordPolicy.validate(request.password());
        String legajo = request.legajo().trim();
        UUID organizationId = state.organizationId();
        if (repo.existsByOrganizationIdAndLegajo(organizationId, legajo)
                || retiredLegajos.isRetired(organizationId, legajo)) {
            throw ApiException.duplicateLegajo();
        }
        User u = User.createForOrganization(organizationId, request.firstNames(), request.lastNames(), state.email(),
                encoder.encode(request.password()), Role.STUDENT, request.termsVersion());
        u.setLegajo(legajo);
        if (request.avatarKey() != null) {
            u.changeAvatar(avatars.promoteInvitation(tokenHash, request.avatarKey(), u.getId()));
        }
        try {
            emailScopeGuard.assertAvailable(u.getOrganizationId(), u.getEmail(), u.getId());
            repo.saveAndFlush(u);
            initialPacks.forNewAccount(u.getId(), u.getOrganizationId(), u.getRole());
        } catch (DataIntegrityViolationException raced) {
            throw registrationConflict(raced);
        }
        termsLog.recordSignUp(u);
        sendOtp(u, tokenHash, organizationId);
    }

    private void resumePendingEmail(User account, InvitationRegisterRequest request, String tokenHash,
                                    UUID organizationId) {
        requireCurrentTerms(request.termsVersion());
        PasswordPolicy.validate(request.password());
        String legajo = request.legajo().trim();
        if (!legajo.equals(account.getLegajo())
                && repo.existsByOrganizationIdAndLegajo(organizationId, legajo)) {
            throw ApiException.duplicateLegajo();
        }
        String avatar = request.avatarKey() == null
                ? account.getAvatarRef()
                : avatars.promoteInvitation(tokenHash, request.avatarKey(), account.getId());
        account.resumeRegistration(request.firstNames(), request.lastNames(), legajo,
                encoder.encode(request.password()));
        if (avatar != null) {
            account.changeAvatar(avatar);
        }
        try {
            repo.saveAndFlush(account);
        } catch (DataIntegrityViolationException raced) {
            throw registrationConflict(raced);
        }
        sendOtp(account, tokenHash, organizationId);
    }

    private void sendOtp(User u, String tokenHash, UUID organizationId) {
        String code = ephemeral.generateOneTimeCode(otpKeyForHash(tokenHash, organizationId), otpProperties.activationTtl());
        mails.send(EmailType.TWO_FACTOR_CODE, u.getId(), u.getEmail(),
                Map.of("firstNames", u.getFirstNames(), "code", code));
    }

    private void requireCurrentTerms(String termsVersion) {
        // DEC-31 / RF-NFR-09: acceptance is required and versioned. DEC-T01/T05: the
        // version is read from the live ACTIVE row, never a fixed property.
        String currentTermsVersion = termsVersions.getActiveVersion()
                .map(TermsVersion::getVersionCode).orElse(null);
        if (termsVersion == null || !termsVersion.equals(currentTermsVersion)) {
            throw ApiException.termsVersionOutdated(
                    "The current Terms and Conditions must be accepted (version "
                            + currentTermsVersion + ").", currentTermsVersion);
        }
    }

    private void rateLimit(String bucket, String token, Duration window, int max, UUID organizationId) {
        String key = namespace(organizationId) + ":" + TokenHashing.sha256Base64Url(token);
        ephemeral.checkRateLimit(bucket, key, window, max)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    private InvitationPeekResponse peek(InvitationTokenState state, InvitationKind kind, String nextStep) {
        return new InvitationPeekResponse(kind.name(), state.email(), state.courseName(),
                state.courseCohortId(), nextStep);
    }

    /**
 * The newest row that ever used the e-mail, deactivated included, so the
 * classification table sees the person as they are today.
 *
 * @param email normalized e-mail the link was sent to
 * @return the newest row, or {@code null} when the address is unknown
 * @param organizationId the organization identifier that scopes the operation.
 */
    private User newestAccount(UUID organizationId, String email) {
        Map<String, User> rows = classifier.latestByEmail(
                repo.findByOrganizationIdAndEmailIn(organizationId, List.of(email)));
        return rows.get(email);
    }

    private String otpKey(String token, UUID organizationId) {
        return otpKeyForHash(TokenHashing.sha256Base64Url(token), organizationId);
    }

    private static String otpKeyForHash(String tokenHash, UUID organizationId) {
        return OTP_PREFIX + namespace(organizationId) + ":" + tokenHash;
    }

    private InvitationTokenState stateFor(String token, UUID organizationId) {
        return tokens.peek(token)
                .filter(state -> organizationId != null && Objects.equals(state.organizationId(), organizationId))
                .orElseThrow(ApiException::invalidInvitation);
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    /**
 * Distinguishes the two unique-key races a registration can hit (e-mail
 * and legajo) so the client receives the right problem type. Mirrors the
 * mapping of the regular registration.
 *
 * @param raced persistence exception raised by the conflicting insert
 * @return API exception identifying the violated constraint
 */
    private static ApiException registrationConflict(DataIntegrityViolationException raced) {
        String cause = raced.getMostSpecificCause().getMessage();
        return cause != null && (cause.contains("uq_users_organization_legajo")
                || cause.contains("uq_users_platform_legajo"))
                ? ApiException.duplicateLegajo()
                : ApiException.duplicateEmail();
    }
}

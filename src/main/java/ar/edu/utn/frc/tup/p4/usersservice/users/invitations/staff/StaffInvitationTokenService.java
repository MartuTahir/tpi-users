package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationPurpose;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationPurposeHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Defines StaffInvitationTokenService for staff invitations. */
// The StageRegistration record documents one @param per component, past the 6-line CommentSize cap.
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"}) // Invite, OTP, and registration challenge share a lifecycle.
public class StaffInvitationTokenService implements InvitationPurposeHandler {
    /** Stores the TOKEN_BYTES value. */
    private static final int TOKEN_BYTES = 32;
    /** Stores the OTP_KEY_PREFIX value. */
    private static final String OTP_KEY_PREFIX = "invit:staff:otp:";
    /** Invitation-purpose discriminator for this handler. */
    private static final InvitationPurpose INVITATION_PURPOSE = InvitationPurpose.STAFF;

    /** Stores the repository value. */
    private final StaffInvitationRepository repository;
    /** Stores the ephemeral value. */
    private final EphemeralTokenService ephemeral;
    /** Stores the properties value. */
    private final StaffInvitationProperties properties;
    /** Parameters Backoffice can change; the invitation lifetime is one of them. */
    private final DynamicParameters dynamicParameters;
    /** Stores the otpProperties value. */
    private final OtpProperties otpProperties;
    /** Stores the objectMapper value. */
    private final ObjectMapper objectMapper;
    /** Cryptographically secure source for invitation links and codes. */
    private final SecureRandom random = new SecureRandom();

    /**
     * @param invitationRepository persisted invitation records
     * @param ephemeralTokenService Redis token and OTP operations
     * @param invitationProperties invitation TTL and policy
     * @param otpConfig OTP lifetime
     * @param mapper JSON mapper for staged registration data
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public StaffInvitationTokenService(StaffInvitationRepository invitationRepository,
                                       EphemeralTokenService ephemeralTokenService,
                                       StaffInvitationProperties invitationProperties, OtpProperties otpConfig,
                                       ObjectMapper mapper, DynamicParameters dynamicParametersCache) {
        this.repository = invitationRepository;
        this.ephemeral = ephemeralTokenService;
        this.properties = invitationProperties;
        this.otpProperties = otpConfig;
        this.objectMapper = mapper;
        this.dynamicParameters = dynamicParametersCache;
    }

    /** This implementation preserves the purpose contract for subclasses. */
    @Override
    public InvitationPurpose purpose() {
        return INVITATION_PURPOSE;
    }

    /**
     * @param whitelistEntry authorized address receiving the invitation
     * @param inviterId user issuing the invitation
     * @param requestId request that led to the invitation, if any
     * @param existingUserId existing pending user, if any
     * @return invitation and raw token for the notification flow
     */
    @Transactional
    public Issued issue(EmailWhitelist whitelistEntry, UUID inviterId, UUID requestId, UUID existingUserId) {
        UUID whitelistEntryId = whitelistEntry.getId();
        Optional<StaffInvitation> existing = repository.findFirstByWhitelistEntryIdAndStateIn(
                whitelistEntryId, liveStates());
        if (existing.isPresent()) {
            throw ApiException.duplicateEmail();
        }
        String rawToken = newToken();
        StaffInvitation invitation = StaffInvitation.create(whitelistEntry, inviterId,
                TokenHashing.sha256Base64Url(rawToken), Instant.now().plus(dynamicParameters.staffInvitationTtl()));
        if (requestId != null) {
            invitation.associateRequest(requestId);
        }
        if (existingUserId != null) {
            invitation.associateUser(existingUserId);
        }
        repository.save(invitation);
        return new Issued(invitation, rawToken);
    }

    /**
     * Performs the peek operation.
     * This implementation preserves the contract for subclasses.
     * @param rawToken the rawToken value
     * @return the operation result
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public StaffInvitation peek(String rawToken) {
        return requireValid(repository.findByTokenHash(hash(rawToken)).orElse(null));
    }

    /**
     * Reads a staff invitation only when it belongs to the selected organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param rawToken the plaintext token from the invitation link.
     * @return the matching staff invitation.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public StaffInvitation peek(String rawToken, UUID organizationId) {
        return requireOrganization(peek(rawToken), organizationId);
    }

    /**
     * Reloads a live invitation and keeps its link token.
     * The page already holds that token, so resending the code must not replace it.
     *
     * @param rawToken the rawToken value
     * @return the same invitation
     */
    @Transactional(noRollbackFor = ApiException.class)
    public StaffInvitation resend(String rawToken) {
        return requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
    }

    /**
     * Resends only a staff invitation in the selected organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param rawToken the plaintext token from the invitation link.
     * @return the updated staff invitation.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public StaffInvitation resend(String rawToken, UUID organizationId) {
        return requireOrganization(resend(rawToken), organizationId);
    }

    /**
     * Performs the resendById operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional
    public Issued resendById(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        requireValid(invitation);
        return rotate(invitation);
    }

    /**
     * Performs the revokeById operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional
    public StaffInvitation revokeById(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        if (!invitation.isLive()) {
            throw ApiException.invalidInvitation();
        }
        invitation.markRevoked(Instant.now());
        repository.save(invitation);
        afterCommit(() -> ephemeral.delete(otpKey(invitation)));
        return invitation;
    }

    /**
     * Performs the revokeByWhitelistEntryId operation.
     * This implementation preserves the contract for subclasses.
     * @param whitelistEntryId the whitelistEntryId value
     */
    @Transactional
    public void revokeByWhitelistEntryId(UUID whitelistEntryId) {
        repository.findFirstByWhitelistEntryIdAndStateIn(whitelistEntryId, liveStates()).ifPresent(invitation -> {
            StaffInvitation locked = repository.findByIdForUpdate(invitation.getId()).orElse(null);
            if (locked != null && locked.isLive()) {
                locked.markRevoked(Instant.now());
                repository.save(locked);
                afterCommit(() -> ephemeral.delete(otpKey(locked)));
            }
        });
    }

    /**
     * Performs the findLive operation.
     * This implementation preserves the contract for subclasses.
     * @param whitelistEntryId the whitelistEntryId value
     * @return the operation result
     */
    @Transactional(readOnly = true)
    public Optional<StaffInvitation> findLive(UUID whitelistEntryId) {
        return repository.findFirstByWhitelistEntryIdAndStateIn(whitelistEntryId, liveStates());
    }

    /**
     * Performs the findInvitationForUpdate operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional
    public Optional<StaffInvitation> findInvitationForUpdate(UUID invitationId) {
        return repository.findByIdForUpdate(invitationId);
    }

    /**
     * Performs the findById operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional(readOnly = true)
    public Optional<StaffInvitation> findById(UUID invitationId) {
        return repository.findById(invitationId);
    }

    /** Expires an initial invitation whose TTL elapsed so a platform retry can issue a fresh link.
     * @param invitationId invitation to expire when its deadline passed
     */
    @Transactional
    public void expireIfPastDeadline(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId).orElse(null);
        Instant now = Instant.now();
        if (invitation != null && invitation.isLive() && !invitation.getExpiresAt().isAfter(now)) {
            invitation.markExpired(now);
            repository.save(invitation);
            afterCommit(() -> ephemeral.delete(otpKey(invitation)));
        }
    }

    /**
     * Performs the supersede operation.
     * This implementation preserves the contract for subclasses.
     * @param invitation the invitation value
     */
    @Transactional
    public void supersede(StaffInvitation invitation) {
        repository.findByIdForUpdate(invitation.getId()).ifPresent(current -> {
            current.markSuperseded(Instant.now());
            repository.save(current);
        });
    }

    /**
     * Performs the consumeAfterOtp operation.
     * This implementation preserves the contract for subclasses.
     * @param rawToken the rawToken value
     * @param code the code value
     * @return the operation result
     */
    @Transactional
    public StaffInvitation consumeAfterOtp(String rawToken, String code) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        String oneTimeKey = otpKey(invitation);
        ephemeral.verifyOneTimeCode(oneTimeKey, code);
        // Redis does not roll back with the database. If a later check fails,
        // put the correct code back so the person can retry it.
        OnRollback.run(() -> ephemeral.save(oneTimeKey, code, otpProperties.activationTtl()));
        invitation.markConsumed(Instant.now());
        return repository.save(invitation);
    }

    /**
     * Consumes a staff invitation OTP only in the selected organization.
     * @param code the verification code supplied by the account holder.
     * @param organizationId the organization identifier that scopes the operation.
     * @param rawToken the plaintext token from the invitation link.
     * @return the consumed staff invitation.
     */
    @Transactional
    public StaffInvitation consumeAfterOtp(String rawToken, String code, UUID organizationId) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        requireOrganization(invitation, organizationId);
        String oneTimeKey = otpKey(invitation);
        ephemeral.verifyOneTimeCode(oneTimeKey, code);
        OnRollback.run(() -> ephemeral.save(oneTimeKey, code, otpProperties.activationTtl()));
        invitation.markConsumed(Instant.now());
        return repository.save(invitation);
    }

    /**
     * @param rawToken one-time token from the staff invitation
     * @param request form details that passed validation
     * @param passwordHash precomputed password hash
     * @param existingUserId pending user to associate, if present
     * @return challenge containing the issued OTP
     */
    @Transactional
    public Challenge stageRegistration(String rawToken, StaffInvitationRegisterRequest request,
                                       String passwordHash, UUID existingUserId) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        if (existingUserId != null) {
            invitation.associateUser(existingUserId);
        }
        invitation.markOtpPending();
        repository.save(invitation);
        StageRegistration stage = new StageRegistration(request.firstNames(), request.lastNames(), passwordHash,
                request.termsVersion(), request.avatarKey());
        String serialized = serialize(stage);
        ephemeral.save(stageKey(invitation), serialized, dynamicParameters.staffInvitationTtl());
        OnRollback.run(() -> ephemeral.delete(stageKey(invitation)));
        return new Challenge(invitation, issueOtp(invitation));
    }

    /**
     * Stages registration only for an invitation owned by the selected organization.
     * @param rawToken the plaintext token from the invitation link.
     * @param request the requested account details.
     * @param passwordHash the encoded password to store.
     * @param existingUserId the existing account identifier, when present.
     * @param organizationId the organization identifier that scopes the operation.
     * @return the pending registration challenge.
     */
    @Transactional
    public Challenge stageRegistration(String rawToken, StaffInvitationRegisterRequest request,
                                       String passwordHash, UUID existingUserId, UUID organizationId) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        requireOrganization(invitation, organizationId);
        if (existingUserId != null) {
            invitation.associateUser(existingUserId);
        }
        invitation.markOtpPending();
        repository.save(invitation);
        StageRegistration stage = new StageRegistration(request.firstNames(), request.lastNames(), passwordHash,
                request.termsVersion(), request.avatarKey());
        String serialized = serialize(stage);
        ephemeral.save(stageKey(invitation), serialized, properties.ttl());
        OnRollback.run(() -> ephemeral.delete(stageKey(invitation)));
        return new Challenge(invitation, issueOtp(invitation));
    }

    /**
     * Performs the consumeRegistration operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional
    public StageRegistration consumeRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        String key = stageKey(invitation);
        String serialized = ephemeral.consume(key).orElseThrow(ApiException::invalidInvitation);
        OnRollback.run(() -> ephemeral.save(key, serialized, dynamicParameters.staffInvitationTtl()));
        try {
            return objectMapper.readValue(serialized, StageRegistration.class);
        } catch (JsonProcessingException exception) {
            ApiException invalidInvitation = ApiException.invalidInvitation();
            invalidInvitation.initCause(exception);
            throw invalidInvitation;
        }
    }

    /**
     * Performs the peekRegistration operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional(readOnly = true, noRollbackFor = ApiException.class)
    public StageRegistration peekRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findById(invitationId).orElseThrow(ApiException::invalidInvitation);
        String serialized = ephemeral.find(stageKey(invitation)).orElseThrow(ApiException::invalidInvitation);
        try {
            return objectMapper.readValue(serialized, StageRegistration.class);
        } catch (JsonProcessingException exception) {
            ApiException invalidInvitation = ApiException.invalidInvitation();
            invalidInvitation.initCause(exception);
            throw invalidInvitation;
        }
    }

    /**
     * Performs the findRegistration operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationId the invitationId value
     * @return the operation result
     */
    @Transactional(readOnly = true)
    public Optional<StageRegistration> findRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findById(invitationId).orElse(null);
        if (invitation == null) {
            return Optional.empty();
        }
        return ephemeral.find(stageKey(invitation)).flatMap(this::deserialize);
    }

    /**
     * Performs the issueOtp operation.
     * This implementation preserves the contract for subclasses.
     * @param invitation invitation whose OTP should be issued
     * @return the generated one-time code
     */
    public String issueOtp(StaffInvitation invitation) {
        return ephemeral.generateOneTimeCode(otpKey(invitation), otpProperties.activationTtl());
    }

    /**
     * @param identifier value whose hash is counted
     * @param window counter window
     * @param max maximum attempts
     * @param bucket logical counter name
     * @return remaining duration when the limit is exceeded
     */
    public Optional<java.time.Duration> checkRateLimit(String bucket, String identifier,
                                                       java.time.Duration window, int max) {
        return ephemeral.checkRateLimit("invit:staff:" + bucket,
                TokenHashing.sha256Base64Url(identifier), window, max);
    }

    /**
     * Performs the enforceRateLimit operation.
     * This implementation preserves the contract for subclasses.
     * @param bucket the bucket value
     * @param identifier the identifier value
     * @param window the window value
     * @param max the max value
     */
    public void enforceRateLimit(String bucket, String identifier,
                                 java.time.Duration window, int max) {
        enforceRateLimit(bucket, identifier, window, max, null);
    }

    /**
     * Applies a separate rate-limit namespace for each organization.
     * @param bucket the rate-limit category.
     * @param identifier the scoped identifier being limited.
     * @param window the rate-limit window.
     * @param max the maximum number of attempts in the rate-limit window.
     * @param organizationId the organization identifier that scopes the operation.
     */
    public void enforceRateLimit(String bucket, String identifier,
                                 java.time.Duration window, int max, UUID organizationId) {
        String namespaced = (organizationId == null ? "platform" : organizationId.toString()) + ":" + identifier;
        checkRateLimit(bucket, namespaced, window, max)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    private StaffInvitation requireOrganization(StaffInvitation invitation, UUID organizationId) {
        if (organizationId != null && !organizationId.equals(invitation.getOrganizationId())) {
            throw ApiException.invalidInvitation();
        }
        return invitation;
    }

    private StaffInvitation requireValid(StaffInvitation invitation) {
        if (invitation == null) {
            throw ApiException.invalidInvitation();
        }
        if (invitation.getState() == StaffInvitationState.LOCKED) {
            throw ApiException.invitationLocked();
        }
        if (!invitation.isLive()) {
            throw ApiException.invalidInvitation();
        }
        if (!invitation.getExpiresAt().isAfter(Instant.now())) {
            invitation.markExpired(Instant.now());
            repository.save(invitation);
            throw ApiException.invalidInvitation();
        }
        return invitation;
    }

    private static String hash(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw ApiException.invalidInvitation();
        }
        return TokenHashing.sha256Base64Url(rawToken);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String serialize(StageRegistration stage) {
        try {
            return objectMapper.writeValueAsString(stage);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize staged staff registration", exception);
        }
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private Optional<StageRegistration> deserialize(String serialized) {
        try {
            return Optional.of(objectMapper.readValue(serialized, StageRegistration.class));
        } catch (JsonProcessingException exception) {
            return Optional.empty();
        }
    }

    private Issued rotate(StaffInvitation invitation) {
        String nextToken = newToken();
        invitation.rotateToken(TokenHashing.sha256Base64Url(nextToken), Instant.now().plus(dynamicParameters.staffInvitationTtl()));
        repository.save(invitation);
        return new Issued(invitation, nextToken);
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private static String otpKey(StaffInvitation invitation) {
        return OTP_KEY_PREFIX + namespace(invitation.getOrganizationId()) + ":" + invitation.getWhitelistEntryId();
    }

    private static String stageKey(StaffInvitation invitation) {
        return "invit:staff:stage:" + namespace(invitation.getOrganizationId()) + ":" + invitation.getId();
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    private static List<StaffInvitationState> liveStates() {
        return List.of(StaffInvitationState.ISSUED, StaffInvitationState.REGISTERING,
                StaffInvitationState.OTP_PENDING);
    }

    public record Issued(StaffInvitation invitation, String rawToken) { }

    public record Challenge(StaffInvitation invitation, String code) { }

    /**
     * The registration waiting for its mailbox code.
     *
     * @param firstNames the given names
     * @param lastNames the family names
     * @param passwordHash the hashed password
     * @param termsVersion the terms version accepted
     * @param avatarKey the pending photo upload, or null
     */
    public record StageRegistration(String firstNames, String lastNames, String passwordHash, String termsVersion,
                                    String avatarKey) { }
}

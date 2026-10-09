package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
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

@Service
public class StaffInvitationTokenService implements InvitationPurposeHandler {
    private static final int TOKEN_BYTES = 32;
    private static final String OTP_KEY_PREFIX = "invit:staff:otp:";

    private final StaffInvitationRepository repository;
    private final EphemeralTokenService ephemeral;
    private final StaffInvitationProperties properties;
    private final OtpProperties otpProperties;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    public StaffInvitationTokenService(StaffInvitationRepository repository, EphemeralTokenService ephemeral,
                                       StaffInvitationProperties properties, OtpProperties otpProperties,
                                       ObjectMapper objectMapper) {
        this.repository = repository;
        this.ephemeral = ephemeral;
        this.properties = properties;
        this.otpProperties = otpProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public InvitationPurpose purpose() {
        return InvitationPurpose.STAFF;
    }

    @Transactional
    public Issued issue(UUID whitelistEntryId, String email, Role role, UUID inviterId,
                       UUID requestId, UUID userId) {
        Optional<StaffInvitation> existing = repository.findFirstByWhitelistEntryIdAndStateIn(
                whitelistEntryId, liveStates());
        if (existing.isPresent()) {
            throw ApiException.duplicateEmail();
        }
        String rawToken = newToken();
        StaffInvitation invitation = repository.save(StaffInvitation.create(whitelistEntryId, email, role,
                inviterId, requestId, userId, TokenHashing.sha256Base64Url(rawToken), 1,
                Instant.now().plus(properties.ttl())));
        return new Issued(invitation, rawToken);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public StaffInvitation peek(String rawToken) {
        return requireValid(repository.findByTokenHash(hash(rawToken)).orElse(null));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Issued resend(String rawToken) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        return rotate(invitation);
    }

    @Transactional
    public Issued resendById(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        requireValid(invitation);
        return rotate(invitation);
    }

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

    @Transactional(readOnly = true)
    public Optional<StaffInvitation> findLive(UUID whitelistEntryId) {
        return repository.findFirstByWhitelistEntryIdAndStateIn(whitelistEntryId, liveStates());
    }

    @Transactional
    public Optional<StaffInvitation> findInvitationForUpdate(UUID invitationId) {
        return repository.findByIdForUpdate(invitationId);
    }

    @Transactional(readOnly = true)
    public Optional<StaffInvitation> findById(UUID invitationId) {
        return repository.findById(invitationId);
    }

    @Transactional
    public void supersede(StaffInvitation invitation) {
        repository.findByIdForUpdate(invitation.getId()).ifPresent(current -> {
            current.markSuperseded(Instant.now());
            repository.save(current);
        });
    }

    @Transactional
    public StaffInvitation consumeAfterOtp(String rawToken, String code) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        ephemeral.verifyOneTimeCode(otpKey(invitation), code);
        invitation.markConsumed(Instant.now());
        return repository.save(invitation);
    }

    @Transactional
    public Challenge stageRegistration(String rawToken, String firstNames, String lastNames,
                                       String passwordHash, String termsVersion, UUID existingUserId) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        if (existingUserId != null) {
            invitation.associateUser(existingUserId);
        }
        invitation.markOtpPending();
        repository.save(invitation);
        StageRegistration stage = new StageRegistration(firstNames, lastNames, passwordHash, termsVersion);
        String serialized = serialize(stage);
        ephemeral.save(stageKey(invitation), serialized, properties.ttl());
        OnRollback.run(() -> ephemeral.delete(stageKey(invitation)));
        return new Challenge(invitation, issueOtp(invitation));
    }

    @Transactional
    public StageRegistration consumeRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findByIdForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        String key = stageKey(invitation);
        String serialized = ephemeral.consume(key).orElseThrow(ApiException::invalidInvitation);
        OnRollback.run(() -> ephemeral.save(key, serialized, properties.ttl()));
        try {
            return objectMapper.readValue(serialized, StageRegistration.class);
        } catch (JsonProcessingException exception) {
            throw ApiException.invalidInvitation();
        }
    }

    @Transactional(readOnly = true)
    public StageRegistration peekRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findById(invitationId).orElseThrow(ApiException::invalidInvitation);
        String serialized = ephemeral.find(stageKey(invitation)).orElseThrow(ApiException::invalidInvitation);
        try {
            return objectMapper.readValue(serialized, StageRegistration.class);
        } catch (JsonProcessingException exception) {
            throw ApiException.invalidInvitation();
        }
    }

    @Transactional(readOnly = true)
    public Optional<StageRegistration> findRegistration(UUID invitationId) {
        StaffInvitation invitation = repository.findById(invitationId).orElse(null);
        if (invitation == null) {
            return Optional.empty();
        }
        return ephemeral.find(stageKey(invitation)).flatMap(this::deserialize);
    }

    public String issueOtp(StaffInvitation invitation) {
        return ephemeral.generateOneTimeCode(otpKey(invitation), otpProperties.activationTtl());
    }

    public Optional<java.time.Duration> checkRateLimit(String bucket, String identifier,
                                                       java.time.Duration window, int max) {
        return ephemeral.checkRateLimit("invit:staff:" + bucket,
                TokenHashing.sha256Base64Url(identifier), window, max);
    }

    public void enforceRateLimit(String bucket, String identifier,
                                 java.time.Duration window, int max) {
        checkRateLimit(bucket, identifier, window, max)
                .ifPresent(remaining -> { throw ApiException.tooManyAttempts(remaining); });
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

    private Optional<StageRegistration> deserialize(String serialized) {
        try {
            return Optional.of(objectMapper.readValue(serialized, StageRegistration.class));
        } catch (JsonProcessingException exception) {
            return Optional.empty();
        }
    }

    private Issued rotate(StaffInvitation invitation) {
        String nextToken = newToken();
        invitation.rotateToken(TokenHashing.sha256Base64Url(nextToken), Instant.now().plus(properties.ttl()));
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
        return OTP_KEY_PREFIX + invitation.getWhitelistEntryId();
    }

    private static String stageKey(StaffInvitation invitation) {
        return "invit:staff:stage:" + invitation.getId();
    }

    private static List<StaffInvitationState> liveStates() {
        return List.of(StaffInvitationState.ISSUED, StaffInvitationState.REGISTERING,
                StaffInvitationState.OTP_PENDING);
    }

    public record Issued(StaffInvitation invitation, String rawToken) { }

    public record Challenge(StaffInvitation invitation, String code) { }

    public record StageRegistration(String firstNames, String lastNames, String passwordHash, String termsVersion) { }
}

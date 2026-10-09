package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationPurpose;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationPurposeHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final SecureRandom random = new SecureRandom();

    public StaffInvitationTokenService(StaffInvitationRepository repository, EphemeralTokenService ephemeral,
                                       StaffInvitationProperties properties, OtpProperties otpProperties) {
        this.repository = repository;
        this.ephemeral = ephemeral;
        this.properties = properties;
        this.otpProperties = otpProperties;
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

    @Transactional(readOnly = true)
    public StaffInvitation peek(String rawToken) {
        return requireValid(repository.findByTokenHash(hash(rawToken)).orElse(null));
    }

    @Transactional
    public Issued resend(String rawToken) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        String nextToken = newToken();
        invitation.rotateToken(TokenHashing.sha256Base64Url(nextToken), Instant.now().plus(properties.ttl()));
        repository.save(invitation);
        return new Issued(invitation, nextToken);
    }

    @Transactional
    public StaffInvitation consumeAfterOtp(String rawToken, String code) {
        StaffInvitation invitation = requireValid(repository.findByTokenHashForUpdate(hash(rawToken)).orElse(null));
        ephemeral.verifyOneTimeCode(otpKey(invitation), code);
        invitation.markConsumed(Instant.now());
        return repository.save(invitation);
    }

    public String issueOtp(StaffInvitation invitation) {
        return ephemeral.generateOneTimeCode(otpKey(invitation), otpProperties.activationTtl());
    }

    public Optional<java.time.Duration> checkRateLimit(String bucket, String identifier,
                                                       java.time.Duration window, int max) {
        return ephemeral.checkRateLimit("invit:staff:" + bucket,
                TokenHashing.sha256Base64Url(identifier), window, max);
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

    private static String otpKey(StaffInvitation invitation) {
        return OTP_KEY_PREFIX + invitation.getWhitelistEntryId();
    }

    private static List<StaffInvitationState> liveStates() {
        return List.of(StaffInvitationState.ISSUED, StaffInvitationState.REGISTERING,
                StaffInvitationState.OTP_PENDING);
    }

    public record Issued(StaffInvitation invitation, String rawToken) { }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.time.Duration;

@Service
public class StaffInvitationHandler {
    private final StaffInvitationTokenService tokens;
    private final UserRepository users;
    private final InstitutionalEmailPolicy emailPolicy;
    private final StaffInvitationProperties properties;
    private final PasswordEncoder encoder;
    private final NotificationEventPublisher mails;
    private final StaffNotificationPort staffNotifications;
    private final String termsVersion;
    private final String frontUrl;

    public StaffInvitationHandler(StaffInvitationTokenService tokens, UserRepository users,
                                  InstitutionalEmailPolicy emailPolicy, StaffInvitationProperties properties,
                                  PasswordEncoder encoder, NotificationEventPublisher mails,
                                  StaffNotificationPort staffNotifications,
                                  @Value("${users.legal.terms-version:v1}") String termsVersion,
                                  @Value("${users.front-url:https://app.tpi.utn.frc}") String frontUrl) {
        this.tokens = tokens;
        this.users = users;
        this.emailPolicy = emailPolicy;
        this.properties = properties;
        this.encoder = encoder;
        this.mails = mails;
        this.staffNotifications = staffNotifications;
        this.termsVersion = termsVersion;
        this.frontUrl = frontUrl;
    }

    @Transactional
    public StaffInvitationPeekResponse peek(String rawToken) {
        tokens.enforceRateLimit("peek", rawToken, Duration.ofMinutes(15), 120);
        StaffInvitation invitation = tokens.peek(rawToken);
        Optional<User> existing = findExisting(invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE).isPresent()) {
            return new StaffInvitationPeekResponse(invitation.getRole(), "sign_in", invitation.getExpiresAt());
        }
        return new StaffInvitationPeekResponse(invitation.getRole(), "register", invitation.getExpiresAt());
    }

    @Transactional
    public StaffInvitationStepResponse register(StaffInvitationRegisterRequest request) {
        tokens.enforceRateLimit("register", request.token(), Duration.ofHours(1), 10);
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
        if (!termsVersion.equals(request.termsVersion())) {
            throw ApiException.validation("La versión de los términos ya no está vigente.");
        }
        PasswordPolicy.validate(request.password());
        String passwordHash = encoder.encode(request.password());
        UUID existingUserId = existing.map(User::getId).orElse(null);
        StaffInvitationTokenService.Challenge challenge = tokens.stageRegistration(request.token(),
                request.firstNames(), request.lastNames(), passwordHash, request.termsVersion(), existingUserId);
        queueOtp(challenge.invitation(), challenge.code(), request.firstNames());
        return new StaffInvitationStepResponse("verify_email");
    }

    @Transactional
    public StaffInvitationStepResponse verifyOtp(String token, String code) {
        tokens.enforceRateLimit("verify-otp", token, Duration.ofMinutes(15), 10);
        StaffInvitation invitation = tokens.consumeAfterOtp(token, code);
        StaffInvitationTokenService.StageRegistration stage = tokens.consumeRegistration(invitation.getId());
        Optional<User> existing = findExisting(invitation.getEmail());
        if (existing.filter(user -> user.getDeletedAt() != null).isPresent()) {
            throw ApiException.invalidInvitation();
        }
        if (existing.isPresent()) {
            User user = existing.get();
            if (user.getAccountStatus() == AccountStatus.ACTIVE) {
                return new StaffInvitationStepResponse("sign_in");
            }
            if (user.getAccountStatus() != AccountStatus.PENDING_EMAIL || user.isEmailVerified()) {
                throw ApiException.invalidInvitation();
            }
            user.resumeRegistration(stage.firstNames(), stage.lastNames(), null, stage.passwordHash());
            user.changeRole(invitation.getRole());
            user.activate();
            users.saveAndFlush(user);
        } else {
            User created = User.create(stage.firstNames(), stage.lastNames(), invitation.getEmail(),
                    stage.passwordHash(), invitation.getRole(), stage.termsVersion());
            created.activate();
            users.saveAndFlush(created);
        }
        return new StaffInvitationStepResponse("login");
    }

    @Transactional
    public void resendOtp(String rawToken) {
        tokens.enforceRateLimit("resend-otp", rawToken, Duration.ofMinutes(15), 3);
        try {
            StaffInvitation invitation = tokens.peek(rawToken);
            StaffInvitationTokenService.StageRegistration stage = tokens.peekRegistration(invitation.getId());
            StaffInvitationTokenService.Issued issued = tokens.resend(rawToken);
            invitation = issued.invitation();
            String rawLink = frontUrl + "/staff-invitation#" + issued.rawToken();
            staffNotifications.staffInvitationIssued(invitation.getId(), invitation.getEmail(), invitation.getRole(),
                    stage.firstNames(), rawLink, invitation.getExpiresAt());
            queueOtp(invitation, tokens.issueOtp(invitation), stage.firstNames());
        } catch (ApiException exception) {
            if (!ErrorTypes.INVALID_INVITATION.equals(exception.getType())) {
                throw exception;
            }
        }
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

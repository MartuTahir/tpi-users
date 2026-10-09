package ar.edu.utn.frc.tup.p4.usersservice.users.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component
public class DefaultStaffNotificationAdapter implements StaffNotificationPort {
    private static final String WHITELIST_AGGREGATE = "whitelist";

    private final NotificationEventPublisher mails;
    private final UserRepository users;

    public DefaultStaffNotificationAdapter(NotificationEventPublisher mails, UserRepository users) {
        this.mails = mails;
        this.users = users;
    }

    @Override
    public void requestSubmitted(UUID requestId, String requestedEmail, String reason) {
        users.findAll().stream()
                .filter(user -> (user.getRole() == Role.ADMIN || user.getRole() == Role.GESTOR)
                        && user.getDeletedAt() == null)
                .forEach(user -> mails.send(EmailType.WHITELIST_SUBMISSION, user.getId(), user.getEmail(),
                        Map.of("emailSolicitado", requestedEmail, "reason", reason == null ? "" : reason)));
    }

    @Override
    public void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                                RequestStatus result, String reason, UUID requesterUserId) {
        users.findByIdAndDeletedAtIsNull(requesterUserId).ifPresent(user -> mails.send(
                EmailType.WHITELIST_DECISION, user.getId(), user.getEmail(), Map.of(
                        "firstNames", firstNames == null ? user.getFirstNames() : firstNames,
                        "emailSolicitado", requestedEmail,
                        "resultado", result.name(),
                        "reason", reason == null ? "" : reason)));
    }

    @Override
    public void staffInvitationIssued(UUID invitationId, String email, Role role,
                                      String firstNames, String rawLink, Instant expiresAt) {
        mails.send(EmailType.STAFF_INVITATION, WHITELIST_AGGREGATE, invitationId, email, Map.of(
                "role", role.name(), "firstNames", firstNames == null ? "" : firstNames,
                "enlace", rawLink, "expiresAt", expiresAt.toString()));
    }
}

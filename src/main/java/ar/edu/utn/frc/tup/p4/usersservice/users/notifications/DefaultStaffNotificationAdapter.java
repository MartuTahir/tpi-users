package ar.edu.utn.frc.tup.p4.usersservice.users.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Defines DefaultStaffNotificationAdapter for staff invitations. */
@Component
public class DefaultStaffNotificationAdapter implements StaffNotificationPort {
    /** Stores the WHITELIST_AGGREGATE value. */
    private static final String WHITELIST_AGGREGATE = "whitelist";

    /** Stores the mails value. */
    private final NotificationEventPublisher mails;
    /** Stores the users value. */
    private final UserRepository users;

    /**
     * Creates the outbox adapter for staff notifications.
     * @param notificationPublisher queues mail requests
     * @param userRepository finds the request recipient
     */
    public DefaultStaffNotificationAdapter(NotificationEventPublisher notificationPublisher,
                                           UserRepository userRepository) {
        this.mails = notificationPublisher;
        this.users = userRepository;
    }

    /** This implementation preserves the request notification contract for subclasses. */
    @Override
    public void requestSubmitted(UUID requestId, String requestedEmail, String reason) {
        users.findAll().stream()
                .filter(user -> (user.getRole() == Role.ADMIN || user.getRole() == Role.GESTOR)
                        && user.getDeletedAt() == null)
                .forEach(user -> mails.send(EmailType.WHITELIST_SUBMISSION, user.getId(), user.getEmail(),
                        Map.of("emailSolicitado", requestedEmail, "reason", reason == null ? "" : reason)));
    }

    /** This implementation preserves the decision notification contract for subclasses. */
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

    /** This implementation preserves the mail contract for subclasses. */
    @Override
    public void staffInvitationIssued(UUID invitationId, String email, Role role,
                                      String firstNames, String rawLink, Instant expiresAt) {
        mails.send(EmailType.STAFF_INVITATION, WHITELIST_AGGREGATE, invitationId, email, Map.of(
                "role", role.name(), "firstNames", firstNames == null ? "" : firstNames,
                "enlace", rawLink, "expiresAt", expiresAt.toString()));
    }
}

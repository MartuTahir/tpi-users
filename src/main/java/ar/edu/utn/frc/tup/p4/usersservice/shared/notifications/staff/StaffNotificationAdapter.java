package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.staff;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Preference-aware outbox adapter for staff lifecycle and invitation mail. */
@Component
@Primary
@SuppressWarnings("PMD.CommentSize")
public class StaffNotificationAdapter implements StaffNotificationPort {

    /** Aggregate type used for invitations delivered before an account exists. */
    private static final String WHITELIST_AGGREGATE = "whitelist";

    /** Outbox mail publisher. */
    private final NotificationEventPublisher mails;

    /** User directory used to resolve lifecycle recipients. */
    private final UserRepository users;

    /** Resolved per-user delivery preferences. */
    private final NotificationPreferenceService preferences;

    /**
     * Creates the adapter around the existing notification and user services.
     * @param mailPublisher transactional mail publisher
     * @param userRepository user directory
     * @param preferenceService preference resolver
     */
    public StaffNotificationAdapter(NotificationEventPublisher mailPublisher,
                                    UserRepository userRepository,
                                    NotificationPreferenceService preferenceService) {
        this.mails = mailPublisher;
        this.users = userRepository;
        this.preferences = preferenceService;
    }

    /**
     * Notifies active ADMIN and GESTOR users unless they opted out.
     * @param requestId request id used as a stable logical source
     * @param requestedEmail requested professor email
     * @param reason request explanation
     */
    @Override
    public void requestSubmitted(UUID requestId, String requestedEmail, String reason) {
        users.findAll().stream()
                .filter(user -> isActiveReviewer(user))
                .filter(user -> isEnabled(user, PreferenceKey.STAFF_ACCESS_REQUESTED))
                .forEach(user -> mails.send(EmailType.WHITELIST_SUBMISSION, user.getId(), user.getEmail(),
                        Map.of("emailSolicitado", requestedEmail, "reason", emptyIfNull(reason))));
    }

    /**
     * Notifies the request owner when the decision preference is enabled.
     * @param requestId request id used as a stable logical source
     * @param requestedEmail requested professor email
     * @param firstNames requester's first names
     * @param result final request status
     * @param reason rejection reason, or empty after approval
     * @param requesterUserId requester's user id
     */
    @Override
    public void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                                RequestStatus result, String reason, UUID requesterUserId) {
        PreferenceKey key = result == RequestStatus.APPROVED
                ? PreferenceKey.STAFF_ACCESS_APPROVED : PreferenceKey.STAFF_ACCESS_REJECTED;
        users.findByIdAndDeletedAtIsNull(requesterUserId)
                .filter(user -> isEnabled(user, key))
                .ifPresent(user -> mails.send(EmailType.WHITELIST_DECISION, user.getId(), user.getEmail(),
                        Map.of("firstNames", firstNames == null ? user.getFirstNames() : firstNames,
                                "emailSolicitado", requestedEmail,
                                "resultado", result.name(), "reason", emptyIfNull(reason))));
    }

    /**
     * Sends the transactional invitation mail independently of lifecycle preferences.
     * @param invitationId invitation aggregate id
     * @param email authorized destination address
     * @param role persisted invitation role
     * @param firstNames invitee's proposed first names
     * @param rawLink bearer link included only in the email event
     * @param expiresAt invitation expiration instant
     */
    @Override
    public void staffInvitationIssued(UUID invitationId, String email, Role role,
                                      String firstNames, String rawLink, Instant expiresAt) {
        mails.send(EmailType.STAFF_INVITATION, WHITELIST_AGGREGATE, invitationId, email, Map.of(
                "role", role.name(), "firstNames", emptyIfNull(firstNames),
                "enlace", rawLink, "expiresAt", expiresAt.toString()));
    }

    private boolean isEnabled(User user, PreferenceKey key) {
        return preferences.getPreferences(user.getId()).getOrDefault(key, true);
    }

    private static boolean isActiveReviewer(User user) {
        return user.getDeletedAt() == null
                && (user.getRole() == Role.ADMIN || user.getRole() == Role.GESTOR);
    }

    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StaffNotificationOutboxIT extends AbstractIntegrationTest {

    @Autowired private UserRepository users;
    @Autowired private EmailWhitelistRepository whitelist;
    @Autowired private StaffInvitationRepository invitations;
    @Autowired private WhitelistRequestRepository requests;
    @Autowired private NotificationPreferenceService preferences;
    @Autowired private StaffNotificationPort notifications;
    @Autowired private StaffInvitationTokenService invitationTokens;
    @Autowired private WhitelistService whitelistService;
    @Autowired private OutboxRepository outbox;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void requestResolutionAndInvitationCommitEventsAtomically() {
        User requester = activeUser(Role.PROFESSOR, "requester");
        User reviewer = activeUser(Role.ADMIN, "reviewer");
        User manager = activeUser(Role.GESTOR, "manager");
        preferences.updatePreference(requester.getId(), PreferenceKey.STAFF_ACCESS_APPROVED, false);
        String inviteeEmail = uniqueEmail("invited");

        UUID requestId = whitelistService.request(requester.getId(), inviteeEmail, "Staff access");
        assertThat(events("EMAIL_WHITELIST_SUBMISSION", Set.of(reviewer.getId(), manager.getId())))
                .hasSize(2);

        AtomicInvitation committed = resolveAndInvite(
                reviewer.getId(), requestId, inviteeEmail, false);

        assertThat(requests.findById(requestId).orElseThrow().getStatus())
                .isEqualTo(RequestStatus.APPROVED);
        assertThat(activeEntry(inviteeEmail, Role.PROFESSOR))
                .hasValueSatisfying(entry -> assertThat(entry.getId())
                        .isEqualTo(committed.whitelistEntryId()));
        assertThat(invitations.findById(committed.invitationId())).isPresent();
        assertThat(events("EMAIL_WHITELIST_DECISION", Set.of(requester.getId()))).isEmpty();
        assertThat(events("EMAIL_WHITELIST_REGISTRATION_INVITATION",
                Set.of(committed.whitelistEntryId()))).hasSize(1);
        List<OutboxEvent> invitationEvents = events("EMAIL_STAFF_INVITATION",
                Set.of(committed.invitationId()));
        assertThat(invitationEvents).hasSize(1);
        assertThat(invitationEvents.getFirst().getPayload()).contains(committed.rawToken());
        assertThat(invitationEvents.getFirst().getEventId()).isNotNull();

        String rollbackEmail = uniqueEmail("rollback");
        UUID rollbackRequestId = whitelistService.request(requester.getId(), rollbackEmail, "Rollback case");
        long outboxCount = outbox.count();
        AtomicInvitation rolledBack = resolveAndInvite(
                reviewer.getId(), rollbackRequestId, rollbackEmail, true);

        assertThat(requests.findById(rollbackRequestId).orElseThrow().getStatus())
                .isEqualTo(RequestStatus.PENDING);
        assertThat(activeEntry(rollbackEmail, Role.PROFESSOR)).isEmpty();
        assertThat(invitations.findById(rolledBack.invitationId())).isEmpty();
        assertThat(outbox.count()).isEqualTo(outboxCount);
    }

    private AtomicInvitation resolveAndInvite(UUID reviewerId, UUID requestId, String email,
                                               boolean rollBack) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        return transaction.execute(status -> {
            whitelistService.resolve(reviewerId, requestId, true, null);
            EmailWhitelist entry = activeEntry(email, Role.PROFESSOR).orElseThrow();
            StaffInvitationTokenService.Issued issued = invitationTokens.issue(
                    entry.getId(), email, Role.PROFESSOR, reviewerId, requestId, null);
            notifications.staffInvitationIssued(issued.invitation().getId(), email, Role.PROFESSOR,
                    "New Staff", "https://front.example/staff-invitation#token=" + issued.rawToken(),
                    issued.invitation().getExpiresAt());
            if (rollBack) {
                status.setRollbackOnly();
            }
            return new AtomicInvitation(entry.getId(), issued.invitation().getId(), issued.rawToken());
        });
    }

    private User activeUser(Role role, String prefix) {
        User user = User.create(prefix, "Staff", uniqueEmail(prefix),
                passwordEncoder.encode("strong-password-1"), role, "terms-v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private List<OutboxEvent> events(String eventType, Set<UUID> aggregateIds) {
        return outbox.findAll().stream()
                .filter(event -> eventType.equals(event.getEventType()))
                .filter(event -> aggregateIds.contains(event.getAggregateId())).toList();
    }

    private Optional<EmailWhitelist> activeEntry(String email, Role role) {
        return whitelist.findAllByDeletedAtIsNull().stream()
                .filter(entry -> email.equals(entry.getEmail()) && role == entry.getRole())
                .findFirst();
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private record AtomicInvitation(UUID whitelistEntryId, UUID invitationId, String rawToken) { }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Import(FakeBackoffice.Config.class)
class StaffNotificationOutboxIT extends AbstractIntegrationTest {

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    @Autowired private UserRepository users;
    @Autowired private OrganizationRepository organizations;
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
    @Autowired private ObjectMapper objectMapper;

    @Test
    void requestNotificationsStayWithinTheirOrganizationAndKeepTheRequestOrigin() throws Exception {
        Organization requestOrganization = organizations.saveAndFlush(Organization.create(
                "staff-request-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                "Request organization"));
        UUID requestOrganizationId = requestOrganization.getId();
        Organization otherOrganization = organizations.saveAndFlush(Organization.create(
                "staff-notice-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                "Other organization"));
        User requester = activeOrganizationUser(Role.PROFESSOR, "org-requester", requestOrganizationId);
        User sameOrganizationReviewer = activeOrganizationUser(Role.ADMIN, "org-reviewer", requestOrganizationId);
        User otherOrganizationReviewer = activeOrganizationUser(Role.GESTOR, "other-reviewer",
                otherOrganization.getId());
        User platformReviewer = activeUser(Role.ADMIN, "platform-reviewer");

        UUID requestId = whitelistService.request(requester.getId(), uniqueEmail("org-request"), "Review TUP");

        List<OutboxEvent> notices = events("EMAIL_WHITELIST_SUBMISSION", Set.of(requestId));
        assertThat(notices).hasSize(1);
        var envelope = objectMapper.readTree(notices.getFirst().getPayload());
        assertThat(envelope.path("organization_id").asText()).isEqualTo(requestOrganizationId.toString());
        assertThat(envelope.path("payload").path("to").asText())
                .isEqualTo(sameOrganizationReviewer.getEmail());
        assertThat(envelope.path("payload").path("to").asText())
                .doesNotContain(otherOrganizationReviewer.getEmail(), platformReviewer.getEmail());
    }

    @Test
    void requestResolutionAndInvitationCommitEventsAtomically() {
        Organization organization = organizations.saveAndFlush(Organization.create(
                "staff-atomic-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                "Staff notification test"));
        User requester = activeOrganizationUser(Role.PROFESSOR, "requester", organization.getId());
        User reviewer = activeOrganizationUser(Role.ADMIN, "reviewer", organization.getId());
        User manager = activeOrganizationUser(Role.GESTOR, "manager", organization.getId());
        preferences.updatePreference(requester.getId(), PreferenceKey.STAFF_ACCESS_APPROVED, false);
        String inviteeEmail = uniqueEmail("invited");

        UUID requestId = whitelistService.request(requester.getId(), inviteeEmail, "Staff access");
        List<OutboxEvent> submissionNotices = events("EMAIL_WHITELIST_SUBMISSION", Set.of(requestId));
        assertThat(submissionNotices).hasSize(2)
                .anySatisfy(event -> assertThat(event.getPayload()).contains(reviewer.getEmail()))
                .anySatisfy(event -> assertThat(event.getPayload()).contains(manager.getEmail()));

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
                Set.of(committed.whitelistEntryId()))).isEmpty();
        List<OutboxEvent> invitationEvents = events("EMAIL_STAFF_INVITATION",
                Set.of(committed.invitationId()));
        assertThat(invitationEvents).hasSize(1);
        assertThat(invitationEvents.getFirst().getPayload()).contains("staff-invitation#");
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
            StaffInvitation invitation = invitations.findAll().stream()
                    .filter(candidate -> entry.getId().equals(candidate.getWhitelistEntryId()))
                    .findFirst().orElseThrow();
            if (rollBack) {
                status.setRollbackOnly();
            }
            return new AtomicInvitation(entry.getId(), invitation.getId());
        });
    }

    private User activeUser(Role role, String prefix) {
        User user = User.create(prefix, "Staff", uniqueEmail(prefix),
                passwordEncoder.encode("strong-password-1"), role, "terms-v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return withPack(users.saveAndFlush(user));
    }

    private User activeOrganizationUser(Role role, String prefix, UUID organizationId) {
        User user = User.createForOrganization(organizationId, "Org", "Staff", uniqueEmail(prefix),
                passwordEncoder.encode("strong-password-1"), role, "terms-v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return withPack(users.saveAndFlush(user));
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
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private record AtomicInvitation(UUID whitelistEntryId, UUID invitationId) { }
}

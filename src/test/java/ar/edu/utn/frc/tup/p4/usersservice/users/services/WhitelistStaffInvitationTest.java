package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalDomainPolicyFixtures;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackActors;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What {@code WhitelistService} does with staff invitations: who may revoke or resend one, and
 * what happens to the invitation that adding an entry queues.
 */
class WhitelistStaffInvitationTest {

    private static final String EMAIL = "ana@utn.edu.ar";
    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final EmailWhitelistRepository entries = mock(EmailWhitelistRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final StaffNotificationPort notifications = mock(StaffNotificationPort.class);
    private final StaffInvitationTokenService tokens = mock(StaffInvitationTokenService.class);
    private WhitelistService service;

    @BeforeEach
    void wire() {
        Organization organization = Organization.create("tup-test", "TUP test");
        when(organizations.findById(ORGANIZATION_ID)).thenReturn(Optional.of(organization));
        when(entries.saveAndFlush(any(EmailWhitelist.class))).thenAnswer(call -> call.getArgument(0));
        service = service(tokens);
    }

    private WhitelistService service(StaffInvitationTokenService tokenService) {
        StaffInvitationProperties properties = new StaffInvitationProperties();
        return new WhitelistService(entries, mock(WhitelistRequestRepository.class), users,
                mock(NotificationEventPublisher.class), mock(AccountEventPublisher.class),
                mock(KafkaTopicsProperties.class), mock(WhitelistRequestExpirationService.class),
                notifications, tokenService, new StaffInvitationPolicy(properties), properties,
                InstitutionalDomainPolicyFixtures.policy(ORGANIZATION_ID, "utn.edu.ar"),
                organizations,
                FactoryPackActors.of(id -> users.findByIdAndDeletedAtIsNull(id).map(User::getRole)),
                new ActiveActorLookup(users), "https://app.example");
    }

    private UUID actor(Role role) {
        User actor = User.createForOrganization(ORGANIZATION_ID, "Test", "Actor", role.name().toLowerCase() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        return actor.getId();
    }

    private StaffInvitation invitation(Role role) {
        return StaffInvitation.create(EmailWhitelist.createForOrganization(ORGANIZATION_ID, EMAIL, role, UUID.randomUUID()), UUID.randomUUID(),
                "a".repeat(43), Instant.now().plusSeconds(3600));
    }

    private static void assertDenied(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.accessDenied().getCode()));
    }

    private static void assertNotFound(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.routeNotFound().getCode()));
    }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidInvitation().getCode()));
    }

    // ---- adding an entry queues the invitation ----

    @Test
    void aNewPersonGetsTheInvitationLinkWithNoFirstName() {
        UUID admin = actor(Role.ADMIN);
        StaffInvitation issued = invitation(Role.PROFESSOR);
        when(tokens.issue(any(), eq(admin), eq(null), eq(null)))
                .thenReturn(new StaffInvitationTokenService.Issued(issued, "raw-token"));

        service.add(admin, EMAIL, "PROFESSOR");

        verify(notifications).staffInvitationIssued(eq(issued.getId()), eq(ORGANIZATION_ID), eq(EMAIL), eq(Role.PROFESSOR), eq(""),
                eq("https://app.example/o/tup-test/staff-invitation#token=raw-token"), any());
        verify(tokens, never()).supersede(any());
    }

    @Test
    void aPendingAccountIsGreetedByNameAndTheInvitationIsTiedToIt() {
        UUID admin = actor(Role.ADMIN);
        User pending = User.create("Ana", "Perez", EMAIL, "$2a$12$h", Role.PROFESSOR, "v1");
        ReflectionTestUtils.setField(pending, "accountStatus", AccountStatus.PENDING_EMAIL);
        when(users.findByOrganizationIdAndEmailIn(eq(ORGANIZATION_ID), any())).thenReturn(List.of(pending));
        StaffInvitation issued = invitation(Role.PROFESSOR);
        when(tokens.issue(any(), eq(admin), eq(null), eq(pending.getId())))
                .thenReturn(new StaffInvitationTokenService.Issued(issued, "raw-token"));

        service.add(admin, EMAIL, "PROFESSOR");

        verify(notifications).staffInvitationIssued(eq(issued.getId()), eq(ORGANIZATION_ID), eq(EMAIL), eq(Role.PROFESSOR), eq("Ana"),
                contains("#token=raw-token"), any());
    }

    @Test
    void anAddressThatAlreadyFinishedSignupIsRefusedWithoutInvitingAnyone() {
        UUID admin = actor(Role.ADMIN);
        User active = User.create("Ana", "Perez", EMAIL, "$2a$12$h", Role.PROFESSOR, "v1");
        ReflectionTestUtils.setField(active, "accountStatus", AccountStatus.ACTIVE);
        when(users.findByOrganizationIdAndEmailIn(eq(ORGANIZATION_ID), any())).thenReturn(List.of(active));

        assertThatThrownBy(() -> service.add(admin, EMAIL, "PROFESSOR")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.alreadyRegistered().getCode()));
        assertThatThrownBy(() -> service.add(admin, EMAIL, "GESTOR")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.alreadyRegisteredAsOtherRole("PROFESSOR").getCode()));

        verify(tokens, never()).issue(any(), any(), any(), any());
        verify(notifications, never()).staffInvitationIssued(any(), any(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void withoutAnInvitationServiceAnEntryIsStillAdded() {
        UUID admin = actor(Role.ADMIN);
        WhitelistService bare = service(null);

        assertThat(bare.add(admin, EMAIL, "PROFESSOR")).isNotNull();

        verify(notifications, never()).staffInvitationIssued(any(), any(), anyString(), any(), anyString(), anyString(), any());
    }

    // ---- revoking ----

    @Test
    void everyPlatformInvitationOperationSaysSoWhenInvitationSupportIsMissing() {
        WhitelistService withoutSupport = service(null);
        UUID invitation = UUID.randomUUID();

        assertThatThrownBy(() -> withoutSupport.issuePlatformAccountInvitation(UUID.randomUUID(), "new@example.edu"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("unavailable");
        assertThatThrownBy(() -> withoutSupport.revokePlatformAccountInvitation(UUID.randomUUID(), invitation))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("unavailable");
        assertThatThrownBy(() -> withoutSupport.resendPlatformAccountInvitation(invitation))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("unavailable");
    }

    @Test
    void revokingNeedsTheInvitationServiceAnExistingActorAndAnExistingInvitation() {
        UUID admin = actor(Role.ADMIN);
        UUID id = UUID.randomUUID();

        assertInvalid(() -> service(null).revokeInvitation(admin, id));
        assertDenied(() -> service.revokeInvitation(UUID.randomUUID(), id));
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.empty());
        assertNotFound(() -> service.revokeInvitation(admin, id));

        verify(tokens, never()).revokeById(any());
    }

    @Test
    void aManagerCannotRevokeTheInvitationOfAnAdmin() {
        UUID manager = actor(Role.GESTOR);
        UUID id = UUID.randomUUID();
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.of(invitation(Role.ADMIN)));

        assertDenied(() -> service.revokeInvitation(manager, id));

        verify(tokens, never()).revokeById(any());
    }

    @Test
    void anAdminRevokesAnInvitation() {
        UUID admin = actor(Role.ADMIN);
        UUID id = UUID.randomUUID();
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.of(invitation(Role.GESTOR)));

        service.revokeInvitation(admin, id);

        verify(tokens).revokeById(id);
    }

    // ---- resending ----

    @Test
    void resendingNeedsTheInvitationServiceAnExistingActorAndAnExistingInvitation() {
        UUID admin = actor(Role.ADMIN);
        UUID id = UUID.randomUUID();

        assertInvalid(() -> service(null).resendInvitation(admin, id));
        assertDenied(() -> service.resendInvitation(UUID.randomUUID(), id));
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.empty());
        assertNotFound(() -> service.resendInvitation(admin, id));

        verify(tokens, never()).resendById(any());
    }

    @Test
    void aManagerCannotResendTheInvitationOfAnAdmin() {
        UUID manager = actor(Role.GESTOR);
        UUID id = UUID.randomUUID();
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.of(invitation(Role.ADMIN)));

        assertDenied(() -> service.resendInvitation(manager, id));

        verify(tokens, never()).resendById(any());
        verify(notifications, never()).staffInvitationIssued(any(), any(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void resendingMailsTheNewLinkAndUsesTheStagedFirstNameWhenThereIsOne() {
        UUID admin = actor(Role.ADMIN);
        StaffInvitation invitation = invitation(Role.PROFESSOR);
        UUID id = invitation.getId();
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.of(invitation));
        when(tokens.resendById(id)).thenReturn(new StaffInvitationTokenService.Issued(invitation, "new-token"));
        when(tokens.findRegistration(id)).thenReturn(Optional.of(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "h", "v1", null)));

        service.resendInvitation(admin, id);

        verify(notifications).staffInvitationIssued(eq(id), eq(ORGANIZATION_ID), eq(EMAIL), eq(Role.PROFESSOR), eq("Ana"),
                eq("https://app.example/o/tup-test/staff-invitation#token=new-token"), any());
    }

    @Test
    void resendingWithNothingStagedLeavesTheFirstNameEmpty() {
        UUID admin = actor(Role.ADMIN);
        StaffInvitation invitation = invitation(Role.PROFESSOR);
        UUID id = invitation.getId();
        when(tokens.findInvitationForUpdate(id)).thenReturn(Optional.of(invitation));
        when(tokens.resendById(id)).thenReturn(new StaffInvitationTokenService.Issued(invitation, "new-token"));
        when(tokens.findRegistration(id)).thenReturn(Optional.empty());

        service.resendInvitation(admin, id);

        verify(notifications).staffInvitationIssued(eq(id), eq(ORGANIZATION_ID), eq(EMAIL), eq(Role.PROFESSOR), eq(""), anyString(), any());
    }
}

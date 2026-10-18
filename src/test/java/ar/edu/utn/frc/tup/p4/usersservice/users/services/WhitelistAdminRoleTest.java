package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackActors;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The role rules {@code WhitelistService.add} applies when the target is ADMIN. */
class WhitelistAdminRoleTest {

    private static final String INTERNAL = "new-admin@frc.utn.edu.ar";
    private static final String EXTERNAL = "new-admin@example.test";

    private final EmailWhitelistRepository entries = mock(EmailWhitelistRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);

    private WhitelistService service(StaffInvitationProperties properties) {
        when(entries.saveAndFlush(any(EmailWhitelist.class))).thenAnswer(call -> call.getArgument(0));
        UUID organizationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        Organization organization = Organization.create("tup-test", "TUP test");
        organization.replaceAllowedEmailDomains(Set.of("frc.utn.edu.ar"));
        when(organizations.findById(organizationId)).thenReturn(Optional.of(organization));
        return new WhitelistService(entries, mock(WhitelistRequestRepository.class), users,
                mock(NotificationEventPublisher.class), mock(AccountEventPublisher.class),
                mock(KafkaTopicsProperties.class), mock(WhitelistRequestExpirationService.class),
                mock(StaffNotificationPort.class), null, new StaffInvitationPolicy(properties), properties,
                new InstitutionalEmailPolicy(organizations, new InstitutionalDomainsProvider(
                        new RegistrationProperties(List.of("utn.edu.ar"), Duration.ofDays(7)))),
                FactoryPackActors.of(id -> users.findByIdAndDeletedAtIsNull(id).map(User::getRole)), "https://app.example");
    }

    private UUID actor(Role role) {
        UUID organizationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        User actor = User.createForOrganization(organizationId, "Test", "Actor",
                role.name().toLowerCase() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        return actor.getId();
    }

    private static StaffInvitationProperties properties(Map<Role, Boolean> emailRequired, List<String> inviters) {
        return new StaffInvitationProperties(Duration.ofHours(168), emailRequired, inviters);
    }

    @Test
    void an_admin_can_whitelist_an_institutional_admin() {
        UUID admin = actor(Role.ADMIN);

        service(new StaffInvitationProperties()).add(admin, INTERNAL, "ADMIN");

        ArgumentCaptor<EmailWhitelist> saved = ArgumentCaptor.forClass(EmailWhitelist.class);
        verify(entries).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().getEmail()).isEqualTo(INTERNAL);
    }

    @Test
    void an_external_address_is_rejected_for_an_admin_by_default() {
        UUID admin = actor(Role.ADMIN);
        WhitelistService service = service(new StaffInvitationProperties());

        assertThatThrownBy(() -> service.add(admin, EXTERNAL, "ADMIN"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED));

        verify(entries, never()).saveAndFlush(any(EmailWhitelist.class));
    }

    @Test
    void an_external_address_stays_blocked_when_the_organization_domain_list_is_restricted() {
        UUID admin = actor(Role.ADMIN);
        WhitelistService service = service(properties(Map.of(Role.ADMIN, false), List.of()));

        assertThatThrownBy(() -> service.add(admin, EXTERNAL, "ADMIN"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED));

        verify(entries, never()).saveAndFlush(any(EmailWhitelist.class));
    }

    @Test
    void configuration_can_narrow_the_pairs_so_an_admin_cannot_invite_an_admin() {
        UUID admin = actor(Role.ADMIN);
        WhitelistService service = service(properties(Map.of(), List.of("ADMIN:GESTOR", "ADMIN:PROFESSOR")));

        assertThatThrownBy(() -> service.add(admin, INTERNAL, "ADMIN"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        verify(entries, never()).saveAndFlush(any(EmailWhitelist.class));

        service.add(admin, INTERNAL, "GESTOR");
        verify(entries).saveAndFlush(any(EmailWhitelist.class));
    }

    @Test
    void a_gestor_cannot_whitelist_an_admin_even_if_configuration_lists_the_pair() {
        UUID gestor = actor(Role.GESTOR);
        WhitelistService service = service(properties(Map.of(), List.of("GESTOR:ADMIN")));

        assertThatThrownBy(() -> service.add(gestor, INTERNAL, "ADMIN"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        verify(entries, never()).saveAndFlush(any(EmailWhitelist.class));
    }

    @Test
    void a_role_outside_the_whitelist_is_rejected() {
        UUID admin = actor(Role.ADMIN);
        WhitelistService service = service(new StaffInvitationProperties());

        assertThatThrownBy(() -> service.add(admin, INTERNAL, "STUDENT")).isInstanceOf(ApiException.class);
        verify(entries, never()).saveAndFlush(any(EmailWhitelist.class));
    }
}

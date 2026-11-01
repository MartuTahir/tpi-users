package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.LastOrgAdminRule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformOrganizationServiceTest {
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final OrganizationLifecycleService lifecycle = mock(OrganizationLifecycleService.class);
    private final WhitelistService whitelist = mock(WhitelistService.class);
    private final AdministratorGuard administrators = mock(AdministratorGuard.class);
    private final OrganizationAuditRecorder audit = mock(OrganizationAuditRecorder.class);
    private final PlatformOrganizationService service = new PlatformOrganizationService(organizations,
            lifecycle, effective, whitelist, mock(StaffInvitationTokenService.class), administrators, audit);

    @Test
    void aPlatformPermissionOnAnOrganizationAccountDoesNotAuthorizePlatformReads() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                UUID.randomUUID(), 1, Set.of("platform.organization.read"))));

        assertThatThrownBy(() -> service.list(actor, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus().value()).isEqualTo(403));
    }

    @Test
    void anUnassignedPlatformAccountDoesNotAuthorizePlatformReads() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));

        assertThatThrownBy(() -> service.list(actor, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus().value()).isEqualTo(403));
    }

    @Test
    void creation_passes_domains_to_the_outbox_without_storing_them_on_the_organization() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.empty());
        Organization organization = Organization.create("new-school", "New School");
        when(lifecycle.create("new-school", "New School")).thenReturn(organization);
        when(organizations.saveAndFlush(organization)).thenReturn(organization);
        when(organizations.save(organization)).thenReturn(organization);
        when(administrators.states(organization.getId())).thenReturn(List.<LastOrgAdminRule.AdminState>of());
        UUID invitationId = UUID.randomUUID();
        StaffInvitation invitation = mock(StaffInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        when(invitation.getEmail()).thenReturn("admin@example.edu");
        when(invitation.getRole()).thenReturn(Role.ADMIN);
        when(invitation.getState()).thenReturn(StaffInvitationState.ISSUED);
        when(whitelist.issueInitialOrganizationAdminInvitation(organization.getId(), actor, "admin@example.edu",
                List.of("example.edu")))
                .thenReturn(invitation);
        PlatformOrganizationCreateRequest request = new PlatformOrganizationCreateRequest("new-school", "New School",
                "admin@example.edu", List.of("Example.EDU"), null, null, null);

        service.create(actor, request);

        verify(audit).publishCreated(organization, List.of("example.edu"));
        assertThat(java.util.Arrays.stream(Organization.class.getDeclaredFields())
                .noneMatch(field -> field.getName().toLowerCase(java.util.Locale.ROOT).contains("emaildomain"))).isTrue();
    }
}

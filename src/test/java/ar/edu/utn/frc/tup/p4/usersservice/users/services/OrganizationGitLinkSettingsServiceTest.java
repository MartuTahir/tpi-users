package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationGitLinkSettingsServiceTest {
    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationGitLinkSettingsService service =
            new OrganizationGitLinkSettingsService(permissions, organizations);

    @Test
    void organization_admin_reads_and_changes_only_their_organization() {
        UUID actorId = UUID.randomUUID();
        Organization organizationA = Organization.create("org-a", "Organization A");
        Organization organizationB = Organization.create("org-b", "Organization B");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationA.getId(), 1,
                Set.of(UsersPermissions.ORGANIZATION_READ, UsersPermissions.ORGANIZATION_WRITE))));
        when(organizations.findById(organizationA.getId())).thenReturn(Optional.of(organizationA));

        // A new organization starts without the requirement.
        assertThat(service.mine(actorId).gitLinkRequired()).isFalse();
        assertThat(service.updateMine(actorId, new GitLinkSetting(true)).gitLinkRequired()).isTrue();

        assertThat(organizationA.isGitLinkRequired()).isTrue();
        assertThat(organizationB.isGitLinkRequired()).isFalse();
        verify(organizations).save(organizationA);
    }

    @Test
    void platform_support_can_change_an_organization_with_platform_permission() {
        UUID actorId = UUID.randomUUID();
        Organization organization = Organization.create("support-org", "Support organization");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 1, Set.of(UsersPermissions.PLATFORM_ORGANIZATION_WRITE))));
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));
        when(organizations.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));

        assertThat(service.updatePlatform(actorId, organization.getId(), new GitLinkSetting(false))
                .gitLinkRequired()).isFalse();
        verify(organizations).save(organization);
    }

    @Test
    void organization_scoped_permission_cannot_be_used_by_a_platform_account() {
        UUID actorId = UUID.randomUUID();
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 1, Set.of(UsersPermissions.ORGANIZATION_WRITE))));

        assertThatThrownBy(() -> service.updateMine(actorId, new GitLinkSetting(false)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
    }
}

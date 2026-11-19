package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MascotSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationMascotSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationMascotSettingsServiceTest {
    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationMascotSettingsService service =
            new OrganizationMascotSettingsService(permissions, organizations);

    @Test
    void organization_admin_reads_and_changes_only_their_organization() {
        UUID actorId = UUID.randomUUID();
        Organization organizationA = Organization.create("org-a", "Organization A");
        Organization organizationB = Organization.create("org-b", "Organization B");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationA.getId(), 1,
                Set.of(UsersPermissions.ORGANIZATION_READ, UsersPermissions.ORGANIZATION_WRITE))));
        when(organizations.findById(organizationA.getId())).thenReturn(Optional.of(organizationA));

        assertThat(service.mine(actorId).mascot()).isEqualTo(Mascot.NONE);
        OrganizationMascotSettingResponse updated =
                service.updateMine(actorId, new MascotSetting(Mascot.ROBOT, true, true, false));

        assertThat(updated.mascot()).isEqualTo(Mascot.ROBOT);
        assertThat(updated.onSignIn()).isTrue();
        assertThat(updated.forStudents()).isTrue();
        assertThat(updated.forStaff()).isFalse();
        assertThat(organizationA.getMascot()).isEqualTo(Mascot.ROBOT);
        assertThat(organizationB.getMascot()).isEqualTo(Mascot.NONE);
        verify(organizations).save(organizationA);
    }

    @Test
    void none_is_stored_with_every_place_off() {
        UUID actorId = UUID.randomUUID();
        Organization organization = Organization.create("org-a", "Organization A");
        organization.changeMascot(Mascot.ROBOT, true, true, true);
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organization.getId(), 1, Set.of(UsersPermissions.ORGANIZATION_WRITE))));
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));

        OrganizationMascotSettingResponse updated =
                service.updateMine(actorId, new MascotSetting(Mascot.NONE, true, true, true));

        assertThat(updated.mascot()).isEqualTo(Mascot.NONE);
        assertThat(updated.onSignIn()).isFalse();
        assertThat(updated.forStudents()).isFalse();
        assertThat(updated.forStaff()).isFalse();
        assertThat(organization.isMascotOnSignIn()).isFalse();
        assertThat(organization.isMascotForStudents()).isFalse();
        assertThat(organization.isMascotForStaff()).isFalse();
    }

    @Test
    void an_actor_of_the_organization_without_the_permission_cannot_read_or_change_it() {
        UUID actorId = UUID.randomUUID();
        Organization organization = Organization.create("org-a", "Organization A");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organization.getId(), 1, Set.of(UsersPermissions.ORGANIZATION_READ))));
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));

        assertThat(service.mine(actorId).mascot()).isEqualTo(Mascot.NONE);
        assertThatThrownBy(() -> service.updateMine(actorId, new MascotSetting(Mascot.ROBOT, true, true, true)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
        assertThat(organization.getMascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void an_unknown_actor_is_refused() {
        UUID actorId = UUID.randomUUID();
        when(permissions.snapshot(actorId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.mine(actorId))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
    }

    @Test
    void organization_scoped_permission_cannot_be_used_by_a_platform_account() {
        UUID actorId = UUID.randomUUID();
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 1, Set.of(UsersPermissions.ORGANIZATION_WRITE))));

        assertThatThrownBy(() -> service.updateMine(actorId, new MascotSetting(Mascot.ROBOT, true, true, true)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
    }
}

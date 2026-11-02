package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TrustedDevicesSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

class OrganizationTrustedDevicesSettingsServiceTest {
    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final TrustedDeviceLimitProvider platformLimit = mock(TrustedDeviceLimitProvider.class);
    private final OrganizationTrustedDevicesSettingsService service =
            new OrganizationTrustedDevicesSettingsService(permissions, organizations, platformLimit);
    private final UUID actorId = UUID.randomUUID();

    @BeforeEach
    void platformLimitIsFive() {
        when(platformLimit.maxDevices()).thenReturn(5);
    }

    @Test
    void an_organization_without_a_value_answers_the_platform_limit() {
        Organization organization = organizationOfActor(UsersPermissions.ORGANIZATION_READ);

        assertThat(service.mine(actorId).trustedDevicesMax()).isEqualTo(5);
        assertThat(organization.getTrustedDevicesMax()).isNull();
    }

    @Test
    void organization_admin_changes_only_their_organization_and_zero_is_kept_as_a_value() {
        Organization organization = organizationOfActor(UsersPermissions.ORGANIZATION_WRITE);
        Organization other = Organization.create("org-other", "Other organization");

        assertThat(service.updateMine(actorId, new TrustedDevicesSetting(0)).trustedDevicesMax()).isZero();

        assertThat(organization.getTrustedDevicesMax()).isZero();
        assertThat(other.getTrustedDevicesMax()).isNull();
        verify(organizations).save(organization);
    }

    @Test
    void reading_the_setting_does_not_allow_changing_it() {
        organizationOfActor(UsersPermissions.ORGANIZATION_READ);

        assertForbidden(() -> service.updateMine(actorId, new TrustedDevicesSetting(1)));
        verify(organizations, never()).save(any(Organization.class));
    }

    @Test
    void platform_operator_changes_any_organization_with_the_platform_permission() {
        Organization organization = Organization.create("support-org", "Support organization");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 1, Set.of(UsersPermissions.PLATFORM_ORGANIZATION_WRITE))));
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));

        assertThat(service.updatePlatform(actorId, organization.getId(), new TrustedDevicesSetting(3))
                .trustedDevicesMax()).isEqualTo(3);
        verify(organizations).save(organization);
    }

    @Test
    void an_organization_permission_does_not_work_for_a_platform_account_nor_the_other_way_round() {
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 1, Set.of(UsersPermissions.ORGANIZATION_WRITE))));
        assertForbidden(() -> service.updateMine(actorId, new TrustedDevicesSetting(1)));

        UUID target = UUID.randomUUID();
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, UUID.randomUUID(), 1, Set.of(UsersPermissions.PLATFORM_ORGANIZATION_WRITE))));
        assertForbidden(() -> service.updatePlatform(actorId, target, new TrustedDevicesSetting(1)));
    }

    private Organization organizationOfActor(String permission) {
        Organization organization = Organization.create("org-a", "Organization A");
        when(permissions.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organization.getId(), 1, Set.of(permission))));
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        return organization;
    }

    private static void assertForbidden(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
    }
}

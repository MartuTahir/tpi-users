package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TrustedDevicesSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationTrustedDevicesAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationTrustedDevicesAuditRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
    private static final Instant NOW = Instant.parse("2026-11-02T12:00:00Z");
    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final TrustedDeviceLimitProvider platformLimit = mock(TrustedDeviceLimitProvider.class);
    private final OrganizationTrustedDevicesAuditRepository audit =
            mock(OrganizationTrustedDevicesAuditRepository.class);
    private final OrganizationTrustedDevicesSettingsService service =
            new OrganizationTrustedDevicesSettingsService(permissions, organizations, platformLimit, audit,
                    Clock.fixed(NOW, ZoneOffset.UTC));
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
    void both_routes_change_the_value_under_the_row_lock() {
        Organization organization = organizationOfActor(UsersPermissions.ORGANIZATION_WRITE);

        service.updateMine(actorId, new TrustedDevicesSetting(2));

        verify(organizations).findByIdForUpdate(organization.getId());
        verify(organizations, never()).findById(organization.getId());
    }

    @Test
    void a_change_records_who_made_it_and_the_value_before_and_after() {
        Organization organization = organizationOfActor(UsersPermissions.ORGANIZATION_WRITE);

        service.updateMine(actorId, new TrustedDevicesSetting(0));
        service.updateMine(actorId, new TrustedDevicesSetting(3));

        ArgumentCaptor<OrganizationTrustedDevicesAuditEntry> rows =
                ArgumentCaptor.forClass(OrganizationTrustedDevicesAuditEntry.class);
        verify(audit, org.mockito.Mockito.times(2)).save(rows.capture());
        OrganizationTrustedDevicesAuditEntry first = rows.getAllValues().get(0);
        assertThat(first.getOrganizationId()).isEqualTo(organization.getId());
        assertThat(first.getActorUserId()).isEqualTo(actorId);
        assertThat(first.getPreviousMax()).isNull();
        assertThat(first.getNextMax()).isZero();
        assertThat(rows.getAllValues().get(1).getPreviousMax()).isZero();
        assertThat(rows.getAllValues().get(1).getNextMax()).isEqualTo(3);
    }

    @Test
    void saving_the_value_already_stored_writes_and_records_nothing() {
        Organization organization = organizationOfActor(UsersPermissions.ORGANIZATION_WRITE);
        organization.setTrustedDevicesMax(4);

        assertThat(service.updateMine(actorId, new TrustedDevicesSetting(4)).trustedDevicesMax()).isEqualTo(4);

        verify(organizations, never()).save(any(Organization.class));
        verify(audit, never()).save(any());
    }

    @Test
    void reading_the_setting_does_not_allow_changing_it() {
        organizationOfActor(UsersPermissions.ORGANIZATION_READ);

        assertForbidden(() -> service.updateMine(actorId, new TrustedDevicesSetting(1)));
        verify(organizations, never()).save(any(Organization.class));
        verify(audit, never()).save(any());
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
        verify(audit).save(any(OrganizationTrustedDevicesAuditEntry.class));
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
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));
        return organization;
    }

    private static void assertForbidden(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
    }
}

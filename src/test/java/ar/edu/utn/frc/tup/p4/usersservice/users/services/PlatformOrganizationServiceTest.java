package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlatformOrganizationServiceTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final PlatformOrganizationService service = new PlatformOrganizationService(organizations,
            mock(OrganizationLifecycleService.class), effective, mock(WhitelistService.class),
            mock(StaffInvitationTokenService.class),
            mock(AdministratorGuard.class), mock(OrganizationAuditRecorder.class),
            mock(OrganizationLifecycleEventBackfillService.class));

    @Test
    void aPlatformPermissionOnAnOrganizationAccountDoesNotAuthorizePlatformReads() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                UUID.randomUUID(), 1, Set.of("platform.organization.read"))));

        assertThatThrownBy(() -> service.list(actor, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        org.assertj.core.api.Assertions.assertThat(exception.getStatus().value()).isEqualTo(403));
    }

    @Test
    void anUnassignedPlatformAccountDoesNotAuthorizePlatformReads() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));

        assertThatThrownBy(() -> service.list(actor, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        org.assertj.core.api.Assertions.assertThat(exception.getStatus().value()).isEqualTo(403));
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationLogoCommandServiceTest {

    private static final String EXTERNAL = "https://cdn.example.edu/logo.png";
    private static final String VERSION = "6f1c0f4e-0000-4000-8000-000000000001";
    private static final String NEXT_VERSION = "6f1c0f4e-0000-4000-8000-000000000002";

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final OrganizationAuditRecorder audit = mock(OrganizationAuditRecorder.class);
    private final OrganizationLogoService logos = mock(OrganizationLogoService.class);
    private final OrganizationLogoUrls logoUrls =
            new OrganizationLogoUrls("/api/users/public", "https://app.example.edu");
    private final OrganizationLogoCommandService commands = new OrganizationLogoCommandService(organizations,
            audit, logos, new PlatformOrganizationSupport(effective, mock(StaffInvitationTokenService.class), logos),
            mock(PlatformTransactionManager.class));

    {
        when(logos.url(any())).thenAnswer(call -> logoUrls.url(call.getArgument(0)));
    }

    @Test
    void everyLogoOperationRequiresThePlatformWritePermission() {
        UUID actor = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.read"))));

        assertForbidden(() -> commands.requestUpload(actor, "image/png", 10));
        assertForbidden(() -> commands.confirm(actor, id, "pending/organizations/x/y.png"));
        assertForbidden(() -> commands.delete(actor, id));
        verify(logos, never()).requestUpload(any(), anyString(), anyLong());
        verify(logos, never()).promote(any(), anyString(), any());
    }

    @Test
    void anUploadUrlIsIssuedForAWriter() {
        UUID actor = writer();
        AvatarUploadResponse signed = new AvatarUploadResponse("https://s/up", "k", Instant.now());
        when(logos.requestUpload(actor, "image/png", 10)).thenReturn(signed);

        assertThat(commands.requestUpload(actor, "image/png", 10)).isSameAs(signed);
    }

    @Test
    void confirmingALogoPromotesItSwapsTheReferenceAndDeletesThePreviousOne() {
        UUID actor = writer();
        Organization org = organization("acme");
        String previous = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(previous);
        String promoted = "organizations/" + org.getId() + "/logo-" + NEXT_VERSION + ".png";
        when(organizations.existsById(org.getId())).thenReturn(true);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));
        when(logos.promote(actor, "pending/k.png", org.getId())).thenReturn(promoted);

        PlatformOrganizationResponse response = commands.confirm(actor, org.getId(), "pending/k.png");

        assertThat(org.getLogoRef()).isEqualTo(promoted);
        assertThat(response.logoUrl()).isEqualTo("/api/users/public/organizations/acme/logo/" + NEXT_VERSION);
        verify(logos).deleteAfterCommit(previous);
        verify(logos).deleteAfterCommit("pending/k.png");
        ArgumentCaptor<OrganizationBranding> next = ArgumentCaptor.forClass(OrganizationBranding.class);
        verify(audit).recordBranding(eq(org.getId()), eq(actor), any(), next.capture());
        assertThat(next.getValue().logoUrl()).isEqualTo(promoted);
    }

    @Test
    void confirmingALogoOverAnExternalUrlClearsTheUrl() {
        UUID actor = writer();
        Organization org = organization("acme");
        org.updateBranding(null, EXTERNAL, null);
        String promoted = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        when(organizations.existsById(org.getId())).thenReturn(true);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));
        when(logos.promote(actor, "pending/k.png", org.getId())).thenReturn(promoted);

        commands.confirm(actor, org.getId(), "pending/k.png");

        assertThat(org.getLogoUrl()).isNull();
        assertThat(org.getLogoRef()).isEqualTo(promoted);
        verify(logos).deleteAfterCommit((String) null);
    }

    @Test
    void theStorageWorkRunsBeforeTheRowLockAndAFailedSwapDiscardsTheCopy() {
        UUID actor = writer();
        Organization org = organization("acme");
        String promoted = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        when(organizations.existsById(org.getId())).thenReturn(true);
        when(logos.promote(actor, "pending/k.png", org.getId())).thenReturn(promoted);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commands.confirm(actor, org.getId(), "pending/k.png"))
                .isInstanceOf(ApiException.class);

        var order = inOrder(logos, organizations);
        order.verify(logos).promote(actor, "pending/k.png", org.getId());
        order.verify(organizations).findByIdForUpdate(org.getId());
        order.verify(logos).discard(promoted);
        verify(logos, never()).deleteAfterCommit(anyString());
    }

    @Test
    void confirmingForAnUnknownOrganizationNeverTouchesTheStorage() {
        UUID actor = writer();
        UUID id = UUID.randomUUID();
        when(organizations.existsById(id)).thenReturn(false);

        assertThatThrownBy(() -> commands.confirm(actor, id, "pending/k.png"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(404));
        verify(logos, never()).promote(any(), anyString(), any());
    }

    @Test
    void deletingTheLogoClearsBothSourcesDeletesTheObjectAndAudits() {
        UUID actor = writer();
        Organization org = organization("acme");
        String ref = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(ref);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        commands.delete(actor, org.getId());

        assertThat(org.getLogoRef()).isNull();
        assertThat(org.getLogoUrl()).isNull();
        verify(logos).deleteAfterCommit(ref);
        verify(audit).recordBranding(eq(org.getId()), eq(actor), any(), any());
    }

    @Test
    void deletingAnExternalLogoUrlIsAuditedWithoutTouchingTheStorage() {
        UUID actor = writer();
        Organization org = organization("acme");
        org.updateBranding(null, EXTERNAL, null);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        commands.delete(actor, org.getId());

        assertThat(org.getLogoUrl()).isNull();
        verify(logos, never()).deleteAfterCommit(anyString());
        verify(audit).recordBranding(eq(org.getId()), eq(actor), any(), any());
    }

    @Test
    void deletingWhenThereIsNoLogoIsANoOp() {
        UUID actor = writer();
        Organization org = organization("acme");
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        commands.delete(actor, org.getId());

        verify(audit, never()).recordBranding(any(), any(), any(), any());
        verify(logos, never()).deleteAfterCommit(anyString());
    }

    private UUID writer() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));
        return actor;
    }

    private static Organization organization(String slug) {
        return Organization.create(slug, "Org " + slug);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(403));
    }
}

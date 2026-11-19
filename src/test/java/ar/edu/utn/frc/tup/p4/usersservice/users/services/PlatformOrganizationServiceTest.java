package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBrandingRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformOrganizationServiceTest {

    private static final String EXTERNAL = "https://cdn.example.edu/logo.png";
    private static final String VERSION = "6f1c0f4e-0000-4000-8000-000000000001";
    private static final String NEXT_VERSION = "6f1c0f4e-0000-4000-8000-000000000002";

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final OrganizationAuditRecorder audit = mock(OrganizationAuditRecorder.class);
    private final OrganizationLogoService logos = mock(OrganizationLogoService.class);
    private final OrganizationLogoUrls logoUrls =
            new OrganizationLogoUrls("/api/users/public", "https://app.example.edu");
    private final OrganizationLifecycleService lifecycle = mock(OrganizationLifecycleService.class);
    {
        when(logos.url(any())).thenAnswer(call -> logoUrls.url(call.getArgument(0)));
    }

    private final StaffInvitationTokenService tokens = mock(StaffInvitationTokenService.class);
    private final WhitelistService whitelist = mock(WhitelistService.class);
    private final OrganizationLifecycleEventBackfillService lifecycleEvents =
            mock(OrganizationLifecycleEventBackfillService.class);
    private final PlatformOrganizationService service = new PlatformOrganizationService(organizations,
            lifecycle, whitelist, tokens, audit, logos,
            new PlatformOrganizationSupport(effective, tokens, logos),
            lifecycleEvents);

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
        when(lifecycle.hasQualifyingAdministrator(organization.getId())).thenReturn(false);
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
                "admin@example.edu", List.of("Example.EDU"), null, null, null, null, null);

        service.create(actor, request);

        verify(lifecycleEvents).publishIfNeeded(organization.getId(), List.of("example.edu"));
        assertThat(java.util.Arrays.stream(Organization.class.getDeclaredFields())
                .noneMatch(field -> field.getName().toLowerCase(java.util.Locale.ROOT).contains("emaildomain"))).isTrue();
    }

    @Test
    void creation_rejects_a_name_another_organization_already_has() {
        UUID actor = writer();
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.empty());
        when(organizations.existsByName("New School")).thenReturn(true);

        assertThatThrownBy(() -> service.create(actor, new PlatformOrganizationCreateRequest("new-school",
                " New School ", "admin@example.edu", List.of(), null, null, null, null, null)))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus().value()).isEqualTo(409);
                    assertThat(exception.getErrors()).extracting(item -> item.get("field")).containsExactly("name");
                });
        verify(lifecycle, never()).create(anyString(), anyString());
    }

    @Test
    void creation_rejects_a_slug_that_belongs_to_an_organization_with_another_name() {
        UUID actor = writer();
        Organization existing = Organization.create("new-school", "Old School");
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.create(actor, new PlatformOrganizationCreateRequest("new-school",
                "New School", "admin@example.edu", List.of(), null, null, null, null, null)))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus().value()).isEqualTo(409);
                    assertThat(exception.getErrors()).extracting(item -> item.get("field")).containsExactly("slug");
                });
        verify(lifecycle, never()).create(anyString(), anyString());
    }

    @Test
    void creation_uses_the_trimmed_name_for_the_check_and_for_the_stored_organization() {
        UUID actor = writer();
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.empty());
        Organization organization = Organization.create("new-school", "New School");
        when(lifecycle.create("new-school", "New School")).thenReturn(organization);
        when(organizations.saveAndFlush(organization)).thenReturn(organization);
        when(organizations.save(organization)).thenReturn(organization);
        StaffInvitation invitation = mock(StaffInvitation.class);
        when(invitation.getId()).thenReturn(UUID.randomUUID());
        when(invitation.getEmail()).thenReturn("admin@example.edu");
        when(invitation.getRole()).thenReturn(Role.ADMIN);
        when(invitation.getState()).thenReturn(StaffInvitationState.ISSUED);
        when(whitelist.issueInitialOrganizationAdminInvitation(organization.getId(), actor, "admin@example.edu",
                List.of())).thenReturn(invitation);

        service.create(actor, new PlatformOrganizationCreateRequest("new-school", "  New School ",
                "admin@example.edu", List.of(), null, null, null, null, null));

        verify(organizations).existsByName("New School");
        verify(lifecycle).create("new-school", "New School");
    }

    @Test
    void a_retry_with_a_padded_name_recovers_the_organization_instead_of_reporting_a_taken_slug() {
        UUID actor = writer();
        Organization existing = Organization.create("new-school", "New School");
        existing.setGitLinkRequired(true);
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.of(existing));
        when(organizations.save(existing)).thenReturn(existing);
        StaffInvitation invitation = mock(StaffInvitation.class);
        when(invitation.getId()).thenReturn(UUID.randomUUID());
        when(invitation.getEmail()).thenReturn("admin@example.edu");
        when(invitation.getRole()).thenReturn(Role.ADMIN);
        when(invitation.getState()).thenReturn(StaffInvitationState.ISSUED);
        when(whitelist.issueInitialOrganizationAdminInvitation(existing.getId(), actor, "admin@example.edu",
                List.of())).thenReturn(invitation);

        service.create(actor, new PlatformOrganizationCreateRequest("new-school", " New School ",
                "admin@example.edu", List.of(), null, null, null, null, null));

        verify(lifecycle, never()).create(anyString(), anyString());
    }

    @Test
    void creation_stores_the_requested_git_link_requirement() {
        assertThat(createSchool(false).isGitLinkRequired()).isFalse();
        assertThat(createSchool(true).isGitLinkRequired()).isTrue();
    }

    @Test
    void creation_requires_the_git_link_when_the_request_omits_it() {
        assertThat(createSchool(null).isGitLinkRequired()).isTrue();
    }

    @Test
    void creation_leaves_the_organization_without_a_mascot() {
        Organization organization = createSchool(null);

        assertThat(organization.getMascot()).isEqualTo(Mascot.NONE);
        assertThat(organization.isMascotOnSignIn()).isFalse();
        assertThat(organization.isMascotForStudents()).isFalse();
        assertThat(organization.isMascotForStaff()).isFalse();
    }

    private Organization createSchool(Boolean gitLinkRequired) {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));
        when(organizations.findBySlugForUpdate("new-school")).thenReturn(Optional.empty());
        Organization organization = Organization.create("new-school", "New School");
        when(lifecycle.create("new-school", "New School")).thenReturn(organization);
        when(organizations.saveAndFlush(organization)).thenReturn(organization);
        when(organizations.save(organization)).thenReturn(organization);
        when(lifecycle.hasQualifyingAdministrator(organization.getId())).thenReturn(false);
        StaffInvitation invitation = mock(StaffInvitation.class);
        when(invitation.getId()).thenReturn(UUID.randomUUID());
        when(invitation.getEmail()).thenReturn("admin@example.edu");
        when(invitation.getRole()).thenReturn(Role.ADMIN);
        when(invitation.getState()).thenReturn(StaffInvitationState.ISSUED);
        when(whitelist.issueInitialOrganizationAdminInvitation(organization.getId(), actor, "admin@example.edu",
                List.of())).thenReturn(invitation);

        service.create(actor, new PlatformOrganizationCreateRequest("new-school", "New School",
                "admin@example.edu", List.of(), null, null, null, null, gitLinkRequired));
        return organization;
    }

    @Test
    void brandingWithoutALogoUrlLeavesAnUploadedLogoAndAnExternalUrlUntouched() {
        UUID actor = writer();
        Organization uploaded = organization("acme");
        String ref = "organizations/" + uploaded.getId() + "/logo-" + VERSION + ".png";
        uploaded.changeLogo(ref);
        when(organizations.findByIdForUpdate(uploaded.getId())).thenReturn(Optional.of(uploaded));

        service.replaceBranding(actor, uploaded.getId(), new OrganizationBrandingRequest("New", null, "#fff"));

        assertThat(uploaded.getLogoRef()).isEqualTo(ref);
        assertThat(uploaded.getStoredDisplayName()).isEqualTo("New");
        assertThat(uploaded.getPrimaryColor()).isEqualTo("#fff");
        verify(logos, never()).deleteAfterCommit(anyString());

        Organization external = organization("beta");
        external.updateBranding(null, EXTERNAL, null);
        when(organizations.findByIdForUpdate(external.getId())).thenReturn(Optional.of(external));

        service.replaceBranding(actor, external.getId(), new OrganizationBrandingRequest("New", null, null));

        assertThat(external.getLogoUrl()).isEqualTo(EXTERNAL);
        assertThat(external.getPrimaryColor()).isNull();
    }

    @Test
    void brandingWithAnExternalUrlReplacesAnUploadedLogoAndDeletesItsObject() {
        UUID actor = writer();
        Organization org = organization("acme");
        String ref = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(ref);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        PlatformOrganizationResponse response = service.replaceBranding(actor, org.getId(),
                new OrganizationBrandingRequest(null, EXTERNAL, null));

        assertThat(org.getLogoRef()).isNull();
        assertThat(response.logoUrl()).isEqualTo(EXTERNAL);
        verify(logos).deleteAfterCommit(ref);
    }

    @Test
    void creatingWithBothAnExternalUrlAndAnUploadedKeyIsRejectedBeforeAnythingIsCreated() {
        UUID actor = writer();
        PlatformOrganizationCreateRequest request = new PlatformOrganizationCreateRequest("acme", "Acme",
                "admin@utn.edu.ar", List.of(), null, EXTERNAL, null, "pending/k.png", null);

        assertThatThrownBy(() -> service.create(actor, request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
        verify(lifecycle, never()).create(anyString(), anyString());
        verify(logos, never()).promote(any(), anyString(), any());
    }

    @Test
    void brandingIsComparedAndAuditedAgainstTheStoredLogoNotTheResolvedPath() {
        UUID actor = writer();
        Organization org = organization("acme");
        String ref = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(ref);
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        service.replaceBranding(actor, org.getId(), new OrganizationBrandingRequest(null, null, "#fff"));

        ArgumentCaptor<OrganizationBranding> previous = ArgumentCaptor
                .forClass(OrganizationBranding.class);
        ArgumentCaptor<OrganizationBranding> next = ArgumentCaptor
                .forClass(OrganizationBranding.class);
        verify(audit).recordBranding(eq(org.getId()), eq(actor), previous.capture(), next.capture());
        assertThat(previous.getValue().logoUrl()).isEqualTo(ref);
        assertThat(next.getValue().logoUrl()).isEqualTo(ref);
        assertThat(org.getLogoRef()).isEqualTo(ref);
    }

    @Test
    void anUnchangedBrandingRequestIsANoOp() {
        UUID actor = writer();
        Organization org = organization("acme");
        org.updateBranding("Acme", EXTERNAL, "#fff");
        when(organizations.findByIdForUpdate(org.getId())).thenReturn(Optional.of(org));

        service.replaceBranding(actor, org.getId(), new OrganizationBrandingRequest("Acme", EXTERNAL, "#fff"));
        service.replaceBranding(actor, org.getId(), new OrganizationBrandingRequest("Acme", null, "#fff"));

        verify(organizations, never()).save(any());
        verify(audit, never()).recordBranding(any(), any(), any(), any());
    }

    @Test
    void updateBrandKeepsTheLogoExclusive() {
        Organization org = organization("acme");
        org.changeLogo("organizations/" + org.getId() + "/logo-" + VERSION + ".png");

        org.updateBrand("Acme", EXTERNAL, null);

        assertThat(org.getLogoUrl()).isEqualTo(EXTERNAL);
        assertThat(org.getLogoRef()).isNull();
    }

    @Test
    void recoveringACreateWhoseGitLinkRequirementDiffersIsAConflictEvenWhenTheFieldIsOmitted() {
        UUID actor = writer();
        Organization existing = organization("acme");
        existing.updateBranding(null, null, null);
        existing.setGitLinkRequired(false);
        when(organizations.findBySlugForUpdate("acme")).thenReturn(Optional.of(existing));
        PlatformOrganizationCreateRequest omitted = new PlatformOrganizationCreateRequest("acme", "Org acme",
                "admin@utn.edu.ar", List.of(), null, null, null, null, null);
        PlatformOrganizationCreateRequest explicitTrue = new PlatformOrganizationCreateRequest("acme", "Org acme",
                "admin@utn.edu.ar", List.of(), null, null, null, null, true);

        assertThatThrownBy(() -> service.create(actor, omitted))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.create(actor, explicitTrue))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(409));
    }

    @Test
    void recoveringACreateWhoseLogoSourceDiffersIsAConflictAndPromotesNothing() {
        UUID actor = writer();
        Organization existing = organization("acme");
        existing.updateBranding(null, null, null);
        when(organizations.findBySlugForUpdate("acme")).thenReturn(Optional.of(existing));
        PlatformOrganizationCreateRequest withKey = new PlatformOrganizationCreateRequest("acme", "Org acme",
                "admin@utn.edu.ar", List.of(), null, null, null, "pending/k.png", null);

        assertThatThrownBy(() -> service.create(actor, withKey))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(409));

        existing.changeLogo("organizations/" + existing.getId() + "/logo-" + VERSION + ".png");
        PlatformOrganizationCreateRequest withoutLogo = new PlatformOrganizationCreateRequest("acme", "Org acme",
                "admin@utn.edu.ar", List.of(), null, null, null, null, null);

        assertThatThrownBy(() -> service.create(actor, withoutLogo))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(409));
        verify(logos, never()).promote(any(), anyString(), any());
        verify(logos, never()).promoteInTransaction(any(), anyString(), any());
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

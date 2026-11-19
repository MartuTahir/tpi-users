package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformOrganizationDomainsServiceTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EffectivePermissionService effective = mock(EffectivePermissionService.class);
    private final InstitutionalDomainsProvider provider = mock(InstitutionalDomainsProvider.class);
    private final PlatformOrganizationDomainsService service = new PlatformOrganizationDomainsService(
            organizations,
            new PlatformOrganizationSupport(effective, mock(StaffInvitationTokenService.class),
                    mock(OrganizationLogoService.class)),
            provider);

    private UUID reader() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.read"))));
        return actor;
    }

    @Test
    void reads_the_domains_of_the_organization_from_backoffice() {
        UUID actor = reader();
        Organization organization = Organization.create("acme", "Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(provider.domains(organization.getId())).thenReturn(List.of("acme.edu", "acme.org"));

        assertThat(service.read(actor, organization.getId())).containsExactly("acme.edu", "acme.org");
    }

    @Test
    void an_unknown_organization_is_a_404_and_asks_backoffice_nothing() {
        UUID actor = reader();
        UUID unknown = UUID.randomUUID();
        when(organizations.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.read(actor, unknown))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getStatus().value()).isEqualTo(404));
        verify(provider, never()).domains(unknown);
    }

    @Test
    void reading_needs_the_platform_read_permission() {
        UUID actor = UUID.randomUUID();
        when(effective.snapshot(actor)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(actor,
                null, 1, Set.of("platform.organization.write"))));

        assertThatThrownBy(() -> service.read(actor, UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getStatus().value()).isEqualTo(403));
    }

    @Test
    void the_optional_read_still_answers_the_domains() {
        UUID actor = reader();
        Organization organization = Organization.create("acme", "Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(provider.domains(organization.getId())).thenReturn(List.of("acme.edu"));

        assertThat(service.readIfAvailable(actor, organization.getId())).contains(List.of("acme.edu"));
    }

    @Test
    void the_optional_read_is_empty_when_backoffice_cannot_be_reached() {
        UUID actor = reader();
        Organization organization = Organization.create("acme", "Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(provider.domains(organization.getId())).thenThrow(ApiException.backofficeUnavailable());

        assertThat(service.readIfAvailable(actor, organization.getId())).isEmpty();
    }

    @Test
    void the_optional_read_keeps_failing_for_an_unknown_organization() {
        UUID actor = reader();
        UUID unknown = UUID.randomUUID();
        when(organizations.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.readIfAvailable(actor, unknown))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getStatus().value()).isEqualTo(404));
    }

    @Test
    void the_response_carries_the_domains_only_after_they_are_added() {
        Organization organization = Organization.create("acme", "Acme");
        PlatformOrganizationResponse bare = PlatformOrganizationResponse.from(organization, null, null);

        assertThat(bare.allowedEmailDomains()).isNull();
        assertThat(bare.withAllowedEmailDomains(List.of("acme.edu")).allowedEmailDomains())
                .containsExactly("acme.edu");
        assertThat(bare.withAllowedEmailDomains(List.of()).allowedEmailDomains()).isEmpty();
    }
}

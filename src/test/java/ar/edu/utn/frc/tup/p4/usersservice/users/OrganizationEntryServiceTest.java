package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.GoogleProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLogoUrls;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrganizationEntryServiceTest {

    @Test
    void only_password_is_advertised_when_google_is_unconfigured() {
        OrganizationEntryService service = service(new GoogleProperties(""));

        assertThat(service.publicContext("tup").accessMethods()).containsExactly("password");
    }

    @Test
    void google_is_advertised_when_a_client_id_is_configured() {
        OrganizationEntryService service = service(new GoogleProperties("client-id"));

        assertThat(service.publicContext("tup").accessMethods()).containsExactly("password", "google");
    }

    @Test
    void the_logo_is_the_uploaded_logo_public_path_or_the_external_url() {
        Organization uploaded = Organization.create("acme", "Acme");
        uploaded.changeLogo("organizations/" + uploaded.getId() + "/logo-6f1c0f4e-0000-4000-8000-000000000001.png");
        Organization external = Organization.create("beta", "Beta");
        external.updateBranding(null, "https://cdn.example.edu/logo.png", null);
        OrganizationRepository repository = mock(OrganizationRepository.class);
        when(repository.findBySlugAndStatus("acme", Organization.Status.ACTIVE)).thenReturn(Optional.of(uploaded));
        when(repository.findBySlugAndStatus("beta", Organization.Status.ACTIVE)).thenReturn(Optional.of(external));
        OrganizationEntryService service = new OrganizationEntryService(repository, new GoogleProperties(""),
                new OrganizationLogoUrls("/api/users/public", "https://app.example.edu"));

        assertThat(service.publicContext("acme").logoUrl())
                .isEqualTo("/api/users/public/organizations/acme/logo/6f1c0f4e-0000-4000-8000-000000000001");
        assertThat(service.publicContext("beta").logoUrl()).isEqualTo("https://cdn.example.edu/logo.png");
    }

    @Test
    void the_sign_in_mascot_is_none_by_default() {
        Organization organization = Organization.create("acme", "Acme");

        assertThat(contextOf(organization).signInMascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void the_sign_in_mascot_is_the_chosen_one_only_when_shown_on_sign_in() {
        Organization shown = Organization.create("acme", "Acme");
        shown.changeMascot(Mascot.ROBOT, true, false, false);
        Organization hidden = Organization.create("acme", "Acme");
        hidden.changeMascot(Mascot.ROBOT, false, true, true);

        assertThat(contextOf(shown).signInMascot()).isEqualTo(Mascot.ROBOT);
        assertThat(contextOf(hidden).signInMascot()).isEqualTo(Mascot.NONE);
    }

    private OrganizationEntryService.OrganizationPublicResponse contextOf(Organization organization) {
        OrganizationRepository repository = mock(OrganizationRepository.class);
        when(repository.findBySlugAndStatus("acme", Organization.Status.ACTIVE))
                .thenReturn(Optional.of(organization));
        return new OrganizationEntryService(repository, new GoogleProperties(""),
                new OrganizationLogoUrls("/api/users/public", "https://app.example.edu")).publicContext("acme");
    }

    private OrganizationEntryService service(GoogleProperties google) {
        OrganizationRepository repository = mock(OrganizationRepository.class);
        Organization organization = mock(Organization.class);
        when(organization.getSlug()).thenReturn("tup");
        when(organization.getName()).thenReturn("TUP");
        when(repository.findBySlugAndStatus("tup", Organization.Status.ACTIVE))
                .thenReturn(Optional.of(organization));
        return new OrganizationEntryService(repository, google,
                new OrganizationLogoUrls("/api/users/public", "https://app.example.edu"));
    }
}

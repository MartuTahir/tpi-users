package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.GoogleProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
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

    private OrganizationEntryService service(GoogleProperties google) {
        OrganizationRepository repository = mock(OrganizationRepository.class);
        Organization organization = mock(Organization.class);
        when(organization.getSlug()).thenReturn("tup");
        when(organization.getName()).thenReturn("TUP");
        when(repository.findBySlugAndStatus("tup", Organization.Status.ACTIVE))
                .thenReturn(Optional.of(organization));
        return new OrganizationEntryService(repository, google);
    }
}

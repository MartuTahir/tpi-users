package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** The social-login domain check accepts any domain, even one the organization lets register. */
@Import(FakeGoogleVerifier.Config.class)
class GoogleLinkGmailRegistrationIT extends AbstractIntegrationTest {

    @Autowired GoogleLinkService google;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @MockitoBean BackofficeParameterClient backoffice;

    @Test
    void aGmailAddressRemainsValidWhenTheOrganizationAllowsOnlyItsInstitutionalDomain() {
        Organization organization = organizations.saveAndFlush(
                Organization.create("google-" + UUID.randomUUID().toString().substring(0, 8), "Google policy"));
        when(backoffice.fetchDomainParameter(organization.getId()))
                .thenReturn(Optional.of(new ParameterValue(List.of("utn.edu.ar"), 1)));
        User user = User.createForOrganization(organization.getId(), "Ana", "Perez",
                "gr-" + UUID.randomUUID() + "@utn.edu.ar", "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);

        var response = google.request(user.getId(),
                FakeGoogleVerifier.credential("sub-" + UUID.randomUUID(), "box-" + UUID.randomUUID() + "@gmail.com"),
                false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
    }

    @Test
    void aGmailAddressIsAcceptedWhenTheOrganizationAlsoLetsGmailRegister() {
        Organization organization = organizations.saveAndFlush(
                Organization.create("google-" + UUID.randomUUID().toString().substring(0, 8), "Google policy"));
        when(backoffice.fetchDomainParameter(organization.getId()))
                .thenReturn(Optional.of(new ParameterValue(List.of("utn.edu.ar", "gmail.com"), 1)));
        User user = User.createForOrganization(organization.getId(), "Ana", "Perez",
                "gr-" + UUID.randomUUID() + "@utn.edu.ar", "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);

        var response = google.request(user.getId(),
                FakeGoogleVerifier.credential("sub-" + UUID.randomUUID(), "box-" + UUID.randomUUID() + "@gmail.com"),
                false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
    }
}

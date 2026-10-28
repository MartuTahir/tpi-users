package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationActivationRequests;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationStudentRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The registration endpoints hand every field of the request to the service in its own place:
 * seven strings in a row are easy to swap and nothing else would notice.
 */
class RegistrationControllerTest {

    private final RegistrationService registration = mock(RegistrationService.class);
    private final OrganizationEntryService organizations = mock(OrganizationEntryService.class);
    private final RegistrationController controller = new RegistrationController(registration, organizations);
    private final UUID organizationId = UUID.randomUUID();

    private void organizationIsActive() {
        Organization organization = mock(Organization.class);
        when(organization.getId()).thenReturn(organizationId);
        when(organizations.requireActive("tup")).thenReturn(organization);
    }

    @Test
    void aStudentRegistrationPassesEachFieldInItsOwnPlace() {
        organizationIsActive();

        controller.registerStudent(new OrganizationStudentRegistrationRequest("Ana Maria", "Perez Gomez", "12345",
                "ana@utn.edu.ar", "a-password", "INVITE-CODE", "v7", "tup"));

        verify(registration).registerStudent("Ana Maria", "Perez Gomez", "12345", "ana@utn.edu.ar",
                "a-password", "INVITE-CODE", "v7", organizationId);
    }

    @Test
    void theRemovedProfessorEndpointStillDelegatesItsFieldsToTheService() {
        controller.registerProfessor(new StaffRegistrationRequest("Ana", "Perez", "ana@utn.edu.ar", "pw", "v7"));

        verify(registration).registerProfessor("Ana", "Perez", "ana@utn.edu.ar", "pw", "v7");
    }

    @Test
    void theRemovedManagerEndpointStillDelegatesItsFieldsToTheService() {
        controller.registerManager(new StaffRegistrationRequest("Beto", "Gomez", "beto@utn.edu.ar", "pw2", "v8"));

        verify(registration).registerManager("Beto", "Gomez", "beto@utn.edu.ar", "pw2", "v8");
    }

    @Test
    void activatingPassesTheTokenAndTheResolvedOrganization() {
        String token = "a".repeat(43);
        organizationIsActive();

        controller.activate(new OrganizationActivationRequests.Activate(token, "tup"));

        verify(registration).activate(token, organizationId);
    }

    @Test
    void resendingAnswersWithTheMessageTheServiceGave() {
        organizationIsActive();
        when(registration.resendActivation("ana@utn.edu.ar", organizationId)).thenReturn("if it exists, we sent it");

        Map<String, String> answer = controller.resendActivation(
                new OrganizationActivationRequests.Resend("ana@utn.edu.ar", "tup"));

        assertThat(answer).containsExactly(Map.entry("message", "if it exists, we sent it"));
    }
}

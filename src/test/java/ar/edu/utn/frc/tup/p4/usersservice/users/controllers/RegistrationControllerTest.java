package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ActivateAccountRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ResendCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StudentRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import org.junit.jupiter.api.Test;

import java.util.Map;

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
    private final RegistrationController controller = new RegistrationController(registration);

    @Test
    void aStudentRegistrationPassesEachFieldInItsOwnPlace() {
        controller.registerStudent(new StudentRegistrationRequest("Ana Maria", "Perez Gomez", "12345",
                "ana@utn.edu.ar", "a-password", "INVITE-CODE", "v7"));

        verify(registration).registerStudent("Ana Maria", "Perez Gomez", "12345", "ana@utn.edu.ar",
                "a-password", "INVITE-CODE", "v7");
    }

    @Test
    void theRemovedProfessorEndpointStillHandsOverToTheServiceWhichAnswersGone() {
        controller.registerProfessor(new StaffRegistrationRequest("Ana", "Perez", "ana@utn.edu.ar", "pw", "v7"));

        verify(registration).registerProfessor("Ana", "Perez", "ana@utn.edu.ar", "pw", "v7");
    }

    @Test
    void theRemovedManagerEndpointStillHandsOverToTheServiceWhichAnswersGone() {
        controller.registerManager(new StaffRegistrationRequest("Beto", "Gomez", "beto@utn.edu.ar", "pw2", "v8"));

        verify(registration).registerManager("Beto", "Gomez", "beto@utn.edu.ar", "pw2", "v8");
    }

    @Test
    void activatingPassesOnlyTheToken() {
        String token = "a".repeat(43);

        controller.activate(new ActivateAccountRequest(token));

        verify(registration).activate(token);
    }

    @Test
    void resendingAnswersWithTheMessageTheServiceGave() {
        when(registration.resendActivation("ana@utn.edu.ar")).thenReturn("if it exists, we sent it");

        Map<String, String> answer = controller.resendActivation(new ResendCodeRequest("ana@utn.edu.ar"));

        assertThat(answer).containsExactly(Map.entry("message", "if it exists, we sent it"));
    }
}

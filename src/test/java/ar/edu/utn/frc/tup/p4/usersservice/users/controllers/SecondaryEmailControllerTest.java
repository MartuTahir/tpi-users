package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The backup-email endpoints act for the signed-in account and for nobody else. */
class SecondaryEmailControllerTest {

    private final SecondaryEmailService service = mock(SecondaryEmailService.class);
    private final SecondaryEmailController controller = new SecondaryEmailController(service);
    private final UUID id = UUID.randomUUID();
    private final GatewayPrincipal principal = new GatewayPrincipal("user", id, null);

    @Test
    void requestingPassesTheAccountTheAddressAndWhetherTheUnlinkWasAccepted() {
        SecondaryEmailRequestResponse response = new SecondaryEmailRequestResponse(
                SecondaryEmailRequestResult.CODE_REQUIRED);
        when(service.request(id, "backup@example.test", true)).thenReturn(response);

        assertThat(controller.request(principal, new SecondaryEmailRequest("backup@example.test", true)))
                .isSameAs(response);
    }

    @Test
    void anUnsetUnlinkFlagCountsAsNotAccepted() {
        controller.request(principal, new SecondaryEmailRequest("backup@example.test", null));

        verify(service).request(id, "backup@example.test", false);
    }

    @Test
    void confirmingPassesTheAccountTheAddressAndTheCode() {
        controller.confirm(principal, new SecondaryEmailConfirmRequest("backup@example.test", "123456"));

        verify(service).confirm(id, "backup@example.test", "123456");
    }

    @Test
    void resendingAndRemovingActForTheSignedInAccount() {
        controller.resend(principal);
        controller.remove(principal);

        verify(service).resend(id);
        verify(service).remove(id);
    }
}

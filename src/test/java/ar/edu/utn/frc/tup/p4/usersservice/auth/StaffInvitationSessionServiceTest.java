package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.StaffInvitationSessionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffInvitationSessionServiceTest {

    private final StaffInvitationHandler invitations = mock(StaffInvitationHandler.class);
    private final StaffInvitationSessionService service = new StaffInvitationSessionService(invitations);

    @Test
    void aNewAccountIsActivatedAndSentToSignIn() {
        UUID organizationId = UUID.randomUUID();
        when(invitations.verifyOtp("token", "code", organizationId)).thenReturn(UUID.randomUUID());

        var step = service.verify("token", "code", organizationId);

        assertThat(step.nextStep()).isEqualTo("sign_in");
        assertThat(step.expiresIn()).isNull();
        verify(invitations).verifyOtp("token", "code", organizationId);
    }

    @Test
    void anAlreadyActiveAccountIsAlsoSentToSignIn() {
        when(invitations.verifyOtp("token", "code", null)).thenReturn(null);

        var step = service.verify("token", "code", null);

        assertThat(step.nextStep()).isEqualTo("sign_in");
        assertThat(step.expiresIn()).isNull();
    }

    @Test
    void aRejectedCodePropagatesTheError() {
        when(invitations.verifyOtp("token", "wrong", null)).thenThrow(new IllegalStateException("invalid"));

        assertThatThrownBy(() -> service.verify("token", "wrong", null))
                .isInstanceOf(IllegalStateException.class);
    }
}

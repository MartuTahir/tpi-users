package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.RecoveryCodesResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionManagementService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

/**
 * The recovery codes are shown once, in the answer of {@code confirm}. Closing
 * the other sessions comes after the activation committed, so it must never
 * cost the person the response that carries them.
 */
class TotpControllerTest {

    private static final List<String> CODES = List.of("AAAAA-BBBBB", "CCCCC-DDDDD");

    private final TotpService totp = mock(TotpService.class);
    private final SessionManagementService sessions = mock(SessionManagementService.class);
    private final TotpController controller = new TotpController(totp, sessions);
    private final UUID user = UUID.randomUUID();

    private GatewayPrincipal principal(String sessionId) {
        return new GatewayPrincipal("user", user, null, sessionId);
    }

    @Test
    void confirmReturnsTheCodesAndClosesTheOtherSessions() {
        when(totp.confirm(user, "123456")).thenReturn(CODES);

        ResponseEntity<RecoveryCodesResponse> answer =
                controller.confirm(principal("current"), new TotpCodeRequest("123456"));

        assertThat(answer.getBody().recoveryCodes()).isEqualTo(CODES);
        verify(sessions).closeOthers(user, "current");
    }

    @Test
    void confirmStillReturnsTheCodesWhenTheOtherSessionsCannotBeClosed() {
        when(totp.confirm(user, "123456")).thenReturn(CODES);
        doThrow(new IllegalStateException("redis unavailable")).when(sessions).closeOthers(user, "current");

        ResponseEntity<RecoveryCodesResponse> answer =
                controller.confirm(principal("current"), new TotpCodeRequest("123456"));

        assertThat(answer.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(answer.getBody().recoveryCodes()).isEqualTo(CODES);
    }

    @Test
    void aPrincipalWithoutASessionClosesNothing() {
        when(totp.confirm(user, "123456")).thenReturn(CODES);

        ResponseEntity<RecoveryCodesResponse> answer =
                controller.confirm(principal(null), new TotpCodeRequest("123456"));

        assertThat(answer.getBody().recoveryCodes()).isEqualTo(CODES);
        verifyNoInteractions(sessions);
    }
}

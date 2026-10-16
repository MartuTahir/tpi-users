package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.StaffInvitationSessionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffInvitationSessionServiceTest {

    @Test
    void alreadyActiveAccountDoesNotOpenASession() {
        StaffInvitationHandler invitations = mock(StaffInvitationHandler.class);
        AuthService auth = mock(AuthService.class);
        SessionCookieService cookies = mock(SessionCookieService.class);
        when(invitations.verifyOtp("token", "code", null)).thenReturn(null);
        StaffInvitationSessionService service = service(invitations, auth, cookies);

        assertThat(service.verify("token", "code", null, mock(HttpServletResponse.class)).nextStep())
                .isEqualTo("sign_in");

        verify(auth, never()).issueInvitationSession(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
        verify(cookies, never()).writeTo(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void codeStaysConsumedWhenOpeningTheSessionFails() {
        StaffInvitationHandler invitations = mock(StaffInvitationHandler.class);
        AuthService auth = mock(AuthService.class);
        SessionCookieService cookies = mock(SessionCookieService.class);
        UUID userId = UUID.randomUUID();
        when(invitations.verifyOtp("token", "code", null)).thenReturn(userId);
        when(auth.issueInvitationSession(userId, null)).thenThrow(new IllegalStateException("session"));
        StaffInvitationSessionService service = service(invitations, auth, cookies);

        assertThatThrownBy(() -> service.verify("token", "code", null, mock(HttpServletResponse.class)))
                .isInstanceOf(IllegalStateException.class);

        verify(invitations).verifyOtp("token", "code", null);
        verify(cookies, never()).writeTo(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void newAccountGetsASessionAfterTheCodeIsConsumed() {
        StaffInvitationHandler invitations = mock(StaffInvitationHandler.class);
        AuthService auth = mock(AuthService.class);
        SessionCookieService cookies = mock(SessionCookieService.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        UUID userId = UUID.randomUUID();
        TokenResponse tokens = new TokenResponse("access", "refresh", 3600);
        when(invitations.verifyOtp("token", "code", null)).thenReturn(userId);
        when(auth.issueInvitationSession(userId, null)).thenReturn(tokens);
        StaffInvitationSessionService service = service(invitations, auth, cookies);

        var step = service.verify("token", "code", null, response);

        assertThat(step.nextStep()).isEqualTo("portal");
        assertThat(step.expiresIn()).isEqualTo(3600L);
        verify(cookies).writeTo(response, tokens);
    }

    private static StaffInvitationSessionService service(StaffInvitationHandler invitations,
                                                         AuthService auth,
                                                         SessionCookieService cookies) {
        return new StaffInvitationSessionService(invitations, auth, cookies, new CommittedTransactions());
    }

    private static final class CommittedTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}

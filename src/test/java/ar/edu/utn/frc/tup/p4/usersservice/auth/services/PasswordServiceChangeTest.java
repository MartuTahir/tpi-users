package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The password change refuses a new password equal to the current one. */
class PasswordServiceChangeTest {

    private static final UUID USER = UUID.randomUUID();
    private static final String CURRENT = "Current-Passw0rd-1";

    private CredentialService credentials;
    private TokenStore store;
    private PasswordService service;
    private AgentTokenRevoker agentTokens;

    @BeforeEach
    void setUp() {
        credentials = mock(CredentialService.class);
        store = mock(TokenStore.class);
        agentTokens = mock(AgentTokenRevoker.class);
        service = new PasswordService(credentials, mock(EphemeralTokenService.class), store,
                mock(NotificationEventPublisher.class), mock(RateLimitProperties.class),
                mock(AccountEventPublisher.class), mock(KafkaTopicsProperties.class), "http://front",
                agentTokens);
    }

    @Test
    void a_new_password_equal_to_the_current_one_is_rejected_and_nothing_changes() {
        when(credentials.verifyPasswordOf(USER, CURRENT)).thenReturn(true);

        assertThatThrownBy(() -> service.change(USER, CURRENT, CURRENT))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getErrors()).hasSize(1);
                    assertThat(e.getErrors().get(0)).containsEntry("field", "new_password");
                    assertThat(e.getErrors().get(0))
                            .containsEntry("code", UsersErrorCode.USERS_PASSWORD_SAME_AS_CURRENT.name());
                });

        verify(credentials, never()).updatePassword(any(), anyString());
        verify(store, never()).deleteSession(any());
        verify(agentTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void changing_the_password_revokes_the_agent_tokens_of_the_account() {
        when(credentials.verifyPasswordOf(USER, CURRENT)).thenReturn(true);
        when(credentials.backupMailbox(USER)).thenReturn(
                new CredentialService.BackupMailbox("professor@example.com", "Prof", "backup@example.com", true));

        service.change(USER, CURRENT, "A-brand-new-Passw0rd!");

        verify(agentTokens).revokeAllForUser(USER, AgentTokenRevoker.Reason.PASSWORD_CHANGED);
    }

    @Test
    void a_wrong_current_password_is_reported_as_such_even_when_both_passwords_match() {
        when(credentials.verifyPasswordOf(USER, CURRENT)).thenReturn(false);

        assertThatThrownBy(() -> service.change(USER, CURRENT, CURRENT))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrors()).isEmpty());

        verify(credentials, never()).updatePassword(any(), anyString());
    }
}

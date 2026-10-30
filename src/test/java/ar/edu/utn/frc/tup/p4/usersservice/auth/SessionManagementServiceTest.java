package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionManagementService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionManagementServiceTest {

    private final TokenStore store = mock(TokenStore.class);
    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final UUID userId = UUID.randomUUID();
    private SessionManagementService sessions;

    @BeforeEach
    void setUp() {
        sessions = new SessionManagementService(store, events,
                new KafkaTopicsProperties("users", "notifications", "audit", "courses"),
                mails, credentials);
                
        when(credentials.backupMailbox(userId)).thenReturn(
                new CredentialService.BackupMailbox("test@example.com", "Test", "test@example.com", true)
        );
    }

    @Test
    void listMarksCurrentSessionAndMapsClientMetadata() {
        when(store.findSessions(userId)).thenReturn(List.of(
                session("current", "family-a", "Mozilla/5.0 (Windows NT 10.0) Chrome/120.0"),
                session("other", "family-b", "Mozilla/5.0 (Android 14) Firefox/121.0")));

        var result = sessions.list(userId, "current");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).current()).isTrue();
        assertThat(result.get(0).device()).isEqualTo("Windows");
        assertThat(result.get(0).browser()).isEqualTo("Chrome");
        assertThat(result.get(1).current()).isFalse();
        assertThat(result.get(1).device()).isEqualTo("Android");
    }

    @Test
    void currentSessionCannotBeClosedRemotely() {
        assertThatThrownBy(() -> sessions.close(userId, "current", "current"))
                .isInstanceOf(ApiException.class);

        verify(store, never()).deleteSession(any(), any());
        verify(mails, never()).send(any(), any(), any(), any());
    }

    @Test
    void closingAnotherSessionRevokesItsFamilyDeletesItAndAudits() {
        when(store.findSession(userId, "other"))
                .thenReturn(Optional.of(session("other", "family-b", "Firefox")));

        sessions.close(userId, "current", "other");

        verify(store).revokeFamily("family-b");
        verify(store).deleteSession(userId, "other");
        verify(events).publish(eq("audit"), eq(userId.toString()),
                eq("SESSIONS_REMOTELY_CLOSED"), eq(1), eq("session"), eq(userId), any());
        verify(mails).send(EmailType.SECURITY_SESSION_CLOSED, userId, "test@example.com", Map.of("firstNames", "Test"));
    }

    @Test
    void closingAnAlreadyMissingSessionIsIdempotent() {
        when(store.findSession(userId, "missing")).thenReturn(Optional.empty());

        sessions.close(userId, "current", "missing");

        verify(store, never()).revokeFamily(any());
        verify(events, never()).publish(any(), any(), any(), any(Integer.class), any(), any(), any());
        verify(mails, never()).send(any(), any(), any(), any());
    }

    @Test
    void closeOthersPreservesCurrentSession() {
        when(store.findSessions(userId)).thenReturn(List.of(
                session("current", "family-a", "Chrome"),
                session("other-a", "family-b", "Firefox"),
                session("other-b", "family-c", "Safari")));

        sessions.closeOthers(userId, "current");

        verify(store, never()).deleteSession(userId, "current");
        verify(store).deleteSession(userId, "other-a");
        verify(store).deleteSession(userId, "other-b");
        verify(store).revokeFamily("family-b");
        verify(store).revokeFamily("family-c");
        verify(mails).send(EmailType.SECURITY_SESSION_CLOSED, userId, "test@example.com", Map.of("firstNames", "Test"));
    }

    private TokenStore.SessionData session(String sid, String familyId, String userAgent) {
        Instant now = Instant.parse("2026-10-06T00:00:00Z");
        return new TokenStore.SessionData(sid, familyId, userAgent, "203.0.113.10",
                "AR", "Cordoba", now, now, 0L);
    }
}

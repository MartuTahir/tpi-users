package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.ResetData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** When a lock is written, when it is not, and what a failed write leaves behind. */
class LoginLockAuditTest {

    private static final String EMAIL = "ana@utn.edu.ar";
    private static final UUID ORGANIZATION = UUID.randomUUID();
    private static final String MARKER = "audit:login-locked:" + ORGANIZATION + ":" + EMAIL;
    private static final String AUDIT_TOPIC = "identity.audit.events";
    private static final Instant NOW = Instant.parse("2026-10-23T10:00:00Z");
    private static final Duration LOCK = Duration.ofSeconds(30);

    private final UUID user = UUID.randomUUID();
    private final CredentialService credentials = mock(CredentialService.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final KafkaTopicsProperties topics = mock(KafkaTopicsProperties.class);
    private final LoginLockAudit audit = new LoginLockAudit(credentials, ephemeral, events, topics,
            mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void theFirstRefusalOfAnExistingAccount() {
        when(topics.identityAuditEvents()).thenReturn(AUDIT_TOPIC);
        when(ephemeral.increment(eq(MARKER), any())).thenReturn(1L);
        when(credentials.findForPasswordReset(EMAIL, ORGANIZATION)).thenReturn(new ResetData(user, EMAIL, "Ana"));
    }

    private void publishFails() {
        doThrow(new IllegalStateException("database unavailable")).when(events)
                .publish(any(), any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void the_first_refusal_of_a_lock_is_written_with_the_time_of_the_injected_clock() {
        audit.locked(EMAIL, ORGANIZATION, LOCK);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(events).publish(eq(AUDIT_TOPIC), eq(user.toString()), eq("LOGIN_LOCKED"), eq(1), eq("user"),
                eq(user), payload.capture());
        assertThat(payload.getValue().toString()).contains(user.toString(), NOW.toString(), "30")
                .doesNotContain(EMAIL);
        verify(ephemeral, never()).delete(any());
    }

    @Test
    void the_rest_of_the_same_lock_writes_nothing_and_does_not_even_look_the_account_up() {
        when(ephemeral.increment(eq(MARKER), any())).thenReturn(2L);

        audit.locked(EMAIL, ORGANIZATION, LOCK);

        verifyNoInteractions(events);
        verify(credentials, never()).findForPasswordReset(any(), any());
    }

    @Test
    void an_address_without_an_account_writes_nothing_and_keeps_its_marker() {
        when(credentials.findForPasswordReset(EMAIL, ORGANIZATION)).thenReturn(null);

        audit.locked(EMAIL, ORGANIZATION, LOCK);

        verifyNoInteractions(events);
        verify(ephemeral, never()).delete(any());
    }

    @Test
    void a_failed_write_releases_the_marker_so_the_next_refusal_of_that_lock_tries_again() {
        publishFails();

        assertThatCode(() -> audit.locked(EMAIL, ORGANIZATION, LOCK)).doesNotThrowAnyException();

        verify(ephemeral).delete(MARKER);
    }

    @Test
    void a_marker_that_cannot_be_released_does_not_change_the_answer_of_the_login() {
        publishFails();
        doThrow(new IllegalStateException("redis unavailable")).when(ephemeral).delete(MARKER);

        assertThatCode(() -> audit.locked(EMAIL, ORGANIZATION, LOCK)).doesNotThrowAnyException();
    }
}

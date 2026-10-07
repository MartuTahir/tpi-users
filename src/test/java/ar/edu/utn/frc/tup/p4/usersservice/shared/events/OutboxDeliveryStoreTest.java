package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OutboxDeliveryStoreTest {

    @Test
    void parksOnTheConfiguredAttemptAndKeepsEarlierFailuresRetryable() {
        OutboxRepository repository = mock(OutboxRepository.class);
        OutboxDeliveryStore store = new OutboxDeliveryStore(repository,
                Duration.ofMinutes(5), Duration.ofSeconds(3), Duration.ofMinutes(5), 2);
        OutboxEvent event = OutboxEvent.pending(UUID.randomUUID(), "TEST_EVENT", "user", UUID.randomUUID(),
                "test-events", "key", "{}");
        UUID outboxId = event.getOutboxId();
        UUID firstToken = UUID.randomUUID();
        event.claim(firstToken, Instant.now().plusSeconds(60));
        when(repository.lockOwned(eq(outboxId), eq(firstToken), any(Instant.class))).thenReturn(Optional.of(event));

        store.scheduleRetry(claim(outboxId, event.getEventId(), firstToken));

        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getNextAttemptAt()).isAfter(Instant.now());

        UUID secondToken = UUID.randomUUID();
        event.claim(secondToken, Instant.now().plusSeconds(60));
        when(repository.lockOwned(eq(outboxId), eq(secondToken), any(Instant.class))).thenReturn(Optional.of(event));

        store.scheduleRetry(claim(outboxId, event.getEventId(), secondToken));

        assertThat(event.getAttempts()).isEqualTo(2);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PARKED);
        assertThat(event.getNextAttemptAt()).isNull();
        assertThat(event.getLeaseToken()).isNull();
        assertThat(event.getLeaseUntil()).isNull();
    }

    @Test
    void rejectsNonPositiveAttemptCeilingAtConstruction() {
        assertThatThrownBy(() -> new OutboxDeliveryStore(mock(OutboxRepository.class),
                Duration.ofMinutes(5), Duration.ofSeconds(3), Duration.ofMinutes(5), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max attempts must be positive");
    }

    private static OutboxClaim claim(UUID outboxId, UUID eventId, UUID token) {
        return new OutboxClaim(outboxId, eventId, "test-events", "key", "{}", token);
    }
}

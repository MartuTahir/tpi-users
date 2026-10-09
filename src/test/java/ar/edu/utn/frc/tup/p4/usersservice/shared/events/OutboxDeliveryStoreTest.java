package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.common.errors.RecordTooLargeException;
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

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxDeliveryStore store = new OutboxDeliveryStore(repository,
            Duration.ofMinutes(5), Duration.ofSeconds(3), Duration.ofMinutes(5), Duration.ofHours(24), registry);

    @Test
    void retryableFailureWithinTheWindowDefersWithBackoff() {
        OutboxEvent event = pending();
        OutboxClaim claim = claim(event);

        store.recordFailure(claim, new IllegalStateException("broker unavailable"));

        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getFirstFailedAt()).isNotNull();
        assertThat(event.getNextAttemptAt()).isAfter(Instant.now());
        assertThat(parkedCount()).isZero();
    }

    @Test
    void terminalFailureParksImmediatelyEvenWithinTheWindow() {
        OutboxEvent event = pending();
        OutboxClaim claim = claim(event);

        store.recordFailure(claim, new RecordTooLargeException("payload too large"));

        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PARKED);
        assertThat(event.getNextAttemptAt()).isNull();
        assertThat(event.getLeaseToken()).isNull();
        assertThat(event.getLeaseUntil()).isNull();
        assertThat(parkedCount()).isEqualTo(1);
    }

    @Test
    void retryableFailureParksOnceTheWindowSinceTheFirstFailureCloses() {
        OutboxEvent event = pending();
        event.recordFailedAttempt(Instant.now().minus(Duration.ofHours(25)));
        OutboxClaim claim = claim(event);

        store.recordFailure(claim, new IllegalStateException("broker unavailable"));

        assertThat(event.getAttempts()).isEqualTo(2);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PARKED);
        assertThat(event.getNextAttemptAt()).isNull();
        assertThat(parkedCount()).isEqualTo(1);
    }

    @Test
    void rejectsNonPositiveRetryWindowAtConstruction() {
        assertThatThrownBy(() -> new OutboxDeliveryStore(repository,
                Duration.ofMinutes(5), Duration.ofSeconds(3), Duration.ofMinutes(5), Duration.ZERO, registry))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("retry window must be positive");
    }

    private OutboxEvent pending() {
        return OutboxEvent.pending(UUID.randomUUID(), "TEST_EVENT", "user", UUID.randomUUID(),
                "test-events", "key", "{}");
    }

    private OutboxClaim claim(OutboxEvent event) {
        UUID token = UUID.randomUUID();
        event.claim(token, Instant.now().plusSeconds(60));
        when(repository.lockOwned(eq(event.getOutboxId()), eq(token), any(Instant.class)))
                .thenReturn(Optional.of(event));
        return new OutboxClaim(event.getOutboxId(), event.getEventId(), "test-events", "key", "{}", token);
    }

    private double parkedCount() {
        return registry.get("users.outbox.events.parked").counter().count();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxEventPublisherTest {

    private final OutboxDeliveryStore store = mock(OutboxDeliveryStore.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxEventPublisher publisher = publisher(Duration.ofMinutes(2), Duration.ofMinutes(5));
    private final OutboxClaim claim = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
            "user-events", "user-123", "{}", UUID.randomUUID());

    @Test
    void sendsStoredSnapshotWithoutAnActiveTransaction() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return CompletableFuture.completedFuture(null);
        });

        publisher.publish(claim);

        var order = inOrder(store, kafka);
        order.verify(store).renewLease(claim);
        order.verify(kafka).send(claim.topic(), claim.messageKey(), claim.payload());
        order.verify(store).markPublished(claim);
        verify(store, never()).recordFailure(eq(claim), any(Throwable.class));
    }

    @Test
    void brokerFailureIsRecordedWithItsCause() {
        when(store.renewLease(claim)).thenReturn(true);
        Throwable failure = new IllegalStateException("broker unavailable");
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload()))
                .thenReturn(CompletableFuture.failedFuture(failure));

        publisher.publish(claim);

        ArgumentCaptor<Throwable> recorded = ArgumentCaptor.forClass(Throwable.class);
        verify(store).recordFailure(eq(claim), recorded.capture());
        assertThat(recorded.getValue()).hasCause(failure);
        verify(store, never()).markPublished(claim);
    }

    @Test
    void sendTimeoutIsRecordedWithoutMarkingPublished() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenReturn(new CompletableFuture<>());
        OutboxEventPublisher shortTimeoutPublisher = publisher(Duration.ofMillis(25), Duration.ofSeconds(1));

        shortTimeoutPublisher.publish(claim);

        verify(store).recordFailure(eq(claim), any(TimeoutException.class));
        verify(store, never()).markPublished(claim);
    }

    @Test
    void sendTimeoutMustBeShorterThanLease() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> publisher(Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    @Test
    void expiredOrReclaimedSnapshotIsNotSent() {
        publisher.publish(claim);

        verify(kafka, never()).send(claim.topic(), claim.messageKey(), claim.payload());
        verify(store, never()).markPublished(claim);
    }

    @Test
    void interruptedWaitPreservesFlagAndReleasesClaim() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenReturn(new CompletableFuture<>());
        Thread.currentThread().interrupt();
        try {
            publisher.publish(claim);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(store).releaseClaim(claim);
            verify(store, never()).markPublished(claim);
            verify(store, never()).recordFailure(eq(claim), any(Throwable.class));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void releaseFailurePreservesInterruptionAndDoesNotRecordFailure() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenReturn(new CompletableFuture<>());
        doThrow(new IllegalStateException("database unavailable")).when(store).releaseClaim(claim);
        Thread.currentThread().interrupt();
        try {
            publisher.publish(claim);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(store).releaseClaim(claim);
            verify(store, never()).markPublished(claim);
            verify(store, never()).recordFailure(eq(claim), any(Throwable.class));
        } finally {
            Thread.interrupted();
        }
    }

    private OutboxEventPublisher publisher(Duration timeout, Duration lease) {
        return new OutboxEventPublisher(store, kafka, timeout, lease);
    }
}

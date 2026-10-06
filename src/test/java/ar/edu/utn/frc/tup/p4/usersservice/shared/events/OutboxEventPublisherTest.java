package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxEventPublisherTest {

    private final OutboxDeliveryStore store = mock(OutboxDeliveryStore.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxEventPublisher publisher = new OutboxEventPublisher(store, kafka);
    private final OutboxClaim claim = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
            "user-events", "user-123", "{}", UUID.randomUUID());

    @Test
    void sendsStoredSnapshotWithoutAnActiveTransaction() {
        when(store.isOwned(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return CompletableFuture.completedFuture(null);
        });

        publisher.publish(claim);

        verify(store).markPublished(claim);
        verify(store, never()).scheduleRetry(claim);
    }

    @Test
    void brokerFailureSchedulesRetry() {
        when(store.isOwned(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));

        publisher.publish(claim);

        verify(store).scheduleRetry(claim);
        verify(store, never()).markPublished(claim);
    }

    @Test
    void expiredOrReclaimedSnapshotIsNotSent() {
        publisher.publish(claim);

        verify(kafka, never()).send(claim.topic(), claim.messageKey(), claim.payload());
        verify(store, never()).markPublished(claim);
    }

    @Test
    void interruptedWaitPreservesFlagAndLeavesLeaseForRecovery() {
        when(store.isOwned(claim)).thenReturn(true);
        when(kafka.send(claim.topic(), claim.messageKey(), claim.payload())).thenReturn(new CompletableFuture<>());
        Thread.currentThread().interrupt();
        try {
            publisher.publish(claim);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(store, never()).markPublished(claim);
            verify(store, never()).scheduleRetry(claim);
        } finally {
            Thread.interrupted();
        }
    }
}

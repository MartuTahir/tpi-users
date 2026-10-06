package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxPollerTest {

    private final OutboxDeliveryStore store = mock(OutboxDeliveryStore.class);
    private final OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
    private final OutboxPoller poller = new OutboxPoller(store, publisher, 100);
    private final OutboxClaim first = claim("user-1");
    private final OutboxClaim second = claim("user-2");

    @Test
    void claimsOneBoundedBatchAndPublishesItsSnapshots() {
        when(store.claimBatch(100)).thenReturn(List.of(first, second));
        poller.publishPending();
        verify(store).claimBatch(100);
        verify(publisher).publish(first);
        verify(publisher).publish(second);
    }

    @Test
    void finalizationFailureDoesNotAbortUnrelatedKeys() {
        when(store.claimBatch(100)).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("database unavailable")).when(publisher).publish(first);
        poller.publishPending();
        verify(publisher).publish(second);
    }

    @Test
    void interruptionStopsBatchAndRemainingLeasesCanExpire() {
        when(store.claimBatch(100)).thenReturn(List.of(first, second));
        doAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return null;
        }).when(publisher).publish(first);
        try {
            poller.publishPending();
            verify(publisher, never()).publish(second);
        } finally {
            Thread.interrupted();
        }
    }

    private static OutboxClaim claim(String key) {
        return new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(), "user-events", key, "{}", UUID.randomUUID());
    }
}

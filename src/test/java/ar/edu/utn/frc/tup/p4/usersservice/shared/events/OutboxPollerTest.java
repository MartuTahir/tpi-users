package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher.PublishOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxPollerTest {

    @Test
    void doesNotHoldOneTransactionOpenForTheWholeBatch() throws NoSuchMethodException {
        // DEC-45b regression: publishPending() must not be @Transactional,
        // or claiming up to 100 rows and publishing them one by one under a
        // single transaction holds the row locks and the DB connection for
        // as long as the whole batch's Kafka round-trips take.
        boolean transactional = OutboxPoller.class
                .getDeclaredMethod("publishPending")
                .isAnnotationPresent(Transactional.class);

        org.assertj.core.api.Assertions.assertThat(transactional).isFalse();
    }

    @Test
    void stopsAsSoonAsThePublisherHasNothingLeftToClaim() {
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        when(publisher.publishNext(OutboxPoller.MAX_ATTEMPTS))
                .thenReturn(PublishOutcome.PUBLISHED, PublishOutcome.PUBLISHED,
                        PublishOutcome.PUBLISHED, PublishOutcome.NOTHING_PENDING);

        new OutboxPoller(publisher).publishPending();

        verify(publisher, times(4)).publishNext(OutboxPoller.MAX_ATTEMPTS);
    }

    @Test
    void stopsTheCycleWhenARowFailsSoItIsNotRetriedInTheSameCall() {
        // The failed row is still the OLDEST pending one, so continuing would
        // re-claim it and spend every remaining attempt back to back inside
        // this same cycle. The attempt budget counts poll cycles, not loop
        // iterations.
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        when(publisher.publishNext(OutboxPoller.MAX_ATTEMPTS)).thenReturn(PublishOutcome.RETRY_LATER);

        new OutboxPoller(publisher).publishPending();

        verify(publisher, times(1)).publishNext(OutboxPoller.MAX_ATTEMPTS);
    }

    @Test
    void keepsDrainingAfterARowIsFinallyAbandoned() {
        // An ABANDONED row is out of the way for good, so the rows behind it
        // deserve their turn in this same cycle.
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        when(publisher.publishNext(OutboxPoller.MAX_ATTEMPTS))
                .thenReturn(PublishOutcome.ABANDONED, PublishOutcome.NOTHING_PENDING);

        new OutboxPoller(publisher).publishPending();

        verify(publisher, times(2)).publishNext(OutboxPoller.MAX_ATTEMPTS);
    }

    @Test
    void stopsWithoutClaimingMoreRowsOnceTheThreadIsInterrupted() {
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        when(publisher.publishNext(OutboxPoller.MAX_ATTEMPTS)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return PublishOutcome.PUBLISHED;
        });

        try {
            new OutboxPoller(publisher).publishPending();

            verify(publisher, times(1)).publishNext(OutboxPoller.MAX_ATTEMPTS);
            verify(publisher, never()).publishNext(-1);
        } finally {
            Thread.interrupted();
        }
    }
}

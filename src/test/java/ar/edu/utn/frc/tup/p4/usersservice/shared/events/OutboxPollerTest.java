package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher.PublishOutcome;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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

        assertThat(transactional).isFalse();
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
    void anAlwaysFailingRowDoesNotBlockANewerOne() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID poisonUserId = UUID.randomUUID();
        UUID newerUserId = UUID.randomUUID();
        OutboxEvent poison = pendingEvent(poisonUserId);
        OutboxEvent newer = pendingEvent(newerUserId);

        when(repository.takeByStatus(eq(OutboxStatus.PENDING), any(), eq(Limit.of(1))))
                .thenAnswer(invocation -> {
                    Instant now = invocation.getArgument(1);
                    if (isDue(poison, now)) {
                        return List.of(poison);
                    }
                    if (isDue(newer, now)) {
                        return List.of(newer);
                    }
                    return List.of();
                });
        when(kafka.send("user-events", poisonUserId.toString(), poison.getPayload()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("payload too large")));
        when(kafka.send("user-events", newerUserId.toString(), newer.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        new OutboxPoller(new OutboxEventPublisher(repository, kafka, Duration.ofSeconds(3))).publishPending();

        assertThat(poison.getAttempts()).isEqualTo(1);
        assertThat(poison.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(poison.getNextAttemptAt()).isAfter(Instant.now());
        assertThat(newer.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        verify(kafka, times(1)).send("user-events", poisonUserId.toString(), poison.getPayload());
        verify(kafka).send("user-events", newerUserId.toString(), newer.getPayload());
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
        } finally {
            Thread.interrupted();
        }
    }

    private boolean isDue(OutboxEvent event, Instant now) {
        return event.getStatus() == OutboxStatus.PENDING
                && (event.getNextAttemptAt() == null || !event.getNextAttemptAt().isAfter(now));
    }

    private OutboxEvent pendingEvent(UUID userId) {
        return OutboxEvent.pending(
                UUID.randomUUID(),
                "STUDENT-REGISTERED",
                "user",
                userId,
                "user-events",
                userId.toString(),
                "{}");
    }
}

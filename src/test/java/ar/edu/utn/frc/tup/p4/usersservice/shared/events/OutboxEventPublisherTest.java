package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxEventPublisherTest {

    private static final int MAX_ATTEMPTS = 3;

    @Test
    void publishesWithTheStoredMessageKeyAndMarksTheEventAsPublished() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID userId = UUID.randomUUID();
        OutboxEvent event = pendingEvent(userId);

        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1)))
                .thenReturn(List.of(event));
        when(kafka.send("user-events", userId.toString(), event.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        boolean claimed = new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS);

        assertThat(claimed).isTrue();
        verify(kafka).send("user-events", userId.toString(), event.getPayload());
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isNotNull();
    }

    @Test
    void returnsFalseWhenNothingIsPending() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1))).thenReturn(List.of());

        boolean claimed = new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS);

        assertThat(claimed).isFalse();
    }

    @Test
    void marksTheEventAsFailedOnceMaxAttemptsIsReached() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID userId = UUID.randomUUID();
        OutboxEvent event = pendingEvent(userId);

        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1)))
                .thenReturn(List.of(event));
        when(kafka.send("user-events", userId.toString(), event.getPayload()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));

        OutboxEventPublisher publisher = new OutboxEventPublisher(repository, kafka);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            publisher.publishNext(MAX_ATTEMPTS);
        }

        assertThat(event.getAttempts()).isEqualTo(MAX_ATTEMPTS);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.FAILED);
        assertThat(event.getPublishedAt()).isNull();
    }

    @Test
    void keepsTheEventPendingBeforeMaxAttemptsIsReached() {
        // DEC-45b: a transient failure must not be abandoned after a single
        // poll cycle - it should stay PENDING and retry on the next one,
        // right up until maxAttempts is actually reached.
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID userId = UUID.randomUUID();
        OutboxEvent event = pendingEvent(userId);

        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1)))
                .thenReturn(List.of(event));
        when(kafka.send("user-events", userId.toString(), event.getPayload()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));

        OutboxEventPublisher publisher = new OutboxEventPublisher(repository, kafka);
        for (int attempt = 0; attempt < MAX_ATTEMPTS - 1; attempt++) {
            publisher.publishNext(MAX_ATTEMPTS);
        }

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void reSetsTheInterruptFlagWithoutRecordingAFailedAttempt() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID userId = UUID.randomUUID();
        OutboxEvent event = pendingEvent(userId);
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> neverCompletes =
                new CompletableFuture<>();

        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1)))
                .thenReturn(List.of(event));
        when(kafka.send("user-events", userId.toString(), event.getPayload()))
                .thenReturn(neverCompletes);

        Thread.currentThread().interrupt();
        try {
            new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS);
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(event.getAttempts()).isZero();
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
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

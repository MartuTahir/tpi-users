package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher.PublishOutcome;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxEventPublisherTest {

    private static final int MAX_ATTEMPTS = 3;

    @Test
    void publishNextIsPublicSoTheTransactionProxyApplies() throws NoSuchMethodException {
        // Spring ignores @Transactional on non-public methods. A package-private
        // publishNext() claims the row inside the repository's short transaction
        // and then mutates a detached entity, so markPublished() and
        // recordFailedAttempt() are never flushed.
        var method = OutboxEventPublisher.class.getDeclaredMethod("publishNext", int.class, Set.class);

        assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
        assertThat(method.isAnnotationPresent(Transactional.class)).isTrue();
    }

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

        PublishOutcome outcome = new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS, new HashSet<>());

        assertThat(outcome).isEqualTo(PublishOutcome.PUBLISHED);
        verify(kafka).send("user-events", userId.toString(), event.getPayload());
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isNotNull();
    }

    @Test
    void reportsNothingPendingWhenTheQueueIsEmpty() {
        OutboxRepository repository = mock(OutboxRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(repository.takeByStatus(OutboxStatus.PENDING, Limit.of(1))).thenReturn(List.of());

        PublishOutcome outcome = new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS, new HashSet<>());

        assertThat(outcome).isEqualTo(PublishOutcome.NOTHING_PENDING);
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
        PublishOutcome last = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            last = publisher.publishNext(MAX_ATTEMPTS, new HashSet<>());
        }

        // The last allowed attempt abandons the row, so later claims no longer see it.
        assertThat(last).isEqualTo(PublishOutcome.ABANDONED);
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
        PublishOutcome outcome = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS - 1; attempt++) {
            outcome = publisher.publishNext(MAX_ATTEMPTS, new HashSet<>());
        }

        // Each call is a new poll, so the row stays PENDING until maxAttempts.
        assertThat(outcome).isEqualTo(PublishOutcome.RETRY_LATER);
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
        PublishOutcome outcome;
        try {
            outcome = new OutboxEventPublisher(repository, kafka).publishNext(MAX_ATTEMPTS, new HashSet<>());
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(outcome).isEqualTo(PublishOutcome.RETRY_LATER);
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

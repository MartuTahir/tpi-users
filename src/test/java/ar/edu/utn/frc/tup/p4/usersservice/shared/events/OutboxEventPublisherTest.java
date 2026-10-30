package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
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
    void localRevocationUsesExistingLeaseAndAcknowledgementWithoutKafka() throws Exception {
        var delivery = mock(ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionRevocationDelivery.class);
        publisher.setRevocations(delivery);
        var local = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
                ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAuthority.DESTINATION,
                "user", "stored-intent", UUID.randomUUID());
        when(store.renewLease(local)).thenReturn(true);

        publisher.publish(local);

        var order = inOrder(store, delivery);
        order.verify(store).renewLease(local);
        order.verify(delivery).deliver("stored-intent");
        order.verify(store).markPublished(local);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void failedLocalDeliveryIsRetriedWithoutAcknowledgingOrPublishingToKafka() throws Exception {
        var delivery = mock(ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionRevocationDelivery.class);
        publisher.setRevocations(delivery);
        var local = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
                ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAuthority.DESTINATION,
                "user", "stored-intent", UUID.randomUUID());
        when(store.renewLease(local)).thenReturn(true);
        var failure = new IllegalStateException("Redis unavailable");
        doThrow(failure).when(delivery).deliver("stored-intent");

        publisher.publish(local);

        verify(store).recordFailure(local, failure);
        verify(store, never()).markPublished(local);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void sendsStoredSnapshotWithoutAnActiveTransaction() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return CompletableFuture.completedFuture(null);
        });

        publisher.publish(claim);

        var order = inOrder(store, kafka);
        order.verify(store).renewLease(claim);
        order.verify(kafka).send(any(ProducerRecord.class));
        order.verify(store).markPublished(claim);
        verify(store, never()).recordFailure(eq(claim), any(Throwable.class));
    }

    @Test
    void reconstructsStoredTraceContextOnlyWhilePublishingTheRetry() {
        OutboxClaim correlated = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
                "user-events", "user-123",
                "{}", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "request-123", UUID.randomUUID());
        when(store.renewLease(correlated)).thenReturn(true);
        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        when(kafka.send(any(ProducerRecord.class)))
                .thenAnswer(invocation -> {
                    assertThat(MDC.get("requestId")).isEqualTo("request-123");
                    assertThat(MDC.get("traceId")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
                    assertThat(MDC.get("traceparent"))
                            .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
                    return CompletableFuture.completedFuture(null);
                });

        publisher.publish(correlated);

        verify(kafka).send(recordCaptor.capture());
        ProducerRecord<String, String> record = recordCaptor.getValue();
        assertThat(record.topic()).isEqualTo("user-events");
        assertThat(record.key()).isEqualTo("user-123");
        assertThat(record.value()).isEqualTo("{}");
        assertThat(new String(record.headers().lastHeader("traceparent").value(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(correlated.traceparent());
        assertThat(new String(record.headers().lastHeader("X-Request-Id").value(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(correlated.requestId());
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("traceparent")).isNull();
    }

    @Test
    void copiesTheEnvelopeOrganizationIntoTheHeaderAndTheLogContext() {
        String organizationId = "7d4f2a6e-1b3c-4e5f-8a9b-0c1d2e3f4a5b";
        String envelope = "{\"event_id\":\"e-1\",\"organization_id\":\"" + organizationId
                + "\",\"payload\":{}}";
        OutboxClaim scoped = new OutboxClaim(UUID.randomUUID(), UUID.randomUUID(),
                "users.events", "user-123", envelope, UUID.randomUUID());
        when(store.renewLease(scoped)).thenReturn(true);
        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            assertThat(MDC.get("organizationId")).isEqualTo(organizationId);
            return CompletableFuture.completedFuture(null);
        });

        publisher.publish(scoped);

        verify(kafka).send(recordCaptor.capture());
        ProducerRecord<String, String> record = recordCaptor.getValue();
        assertThat(new String(record.headers().lastHeader("organization_id").value(),
                java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(organizationId);
        assertThat(record.value()).isEqualTo(envelope);
        assertThat(MDC.get("organizationId")).isNull();
    }

    @Test
    void leavesTheOrganizationHeaderOutWhenTheEnvelopeHasNone() {
        assertThat(OutboxEventPublisher.organizationOf("{}")).isNull();
        assertThat(OutboxEventPublisher.organizationOf("{\"organization_id\":null}")).isNull();
        assertThat(OutboxEventPublisher.organizationOf("{\"organization_id\":\"not-a-uuid\"}")).isNull();
        assertThat(OutboxEventPublisher.organizationOf("not json")).isNull();
        assertThat(OutboxEventPublisher.organizationOf(null)).isNull();
    }

    @Test
    void brokerFailureIsRecordedWithItsCause() {
        when(store.renewLease(claim)).thenReturn(true);
        Throwable failure = new IllegalStateException("broker unavailable");
        when(kafka.send(any(ProducerRecord.class)))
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
        when(kafka.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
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

        verify(kafka, never()).send(any(ProducerRecord.class));
        verify(store, never()).markPublished(claim);
    }

    @Test
    void interruptedWaitPreservesFlagAndReleasesClaim() {
        when(store.renewLease(claim)).thenReturn(true);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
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
        when(kafka.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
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

package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Import;
import org.springframework.core.convert.ConversionService;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Real MySQL, real Spring transaction proxies, and controlled Kafka acknowledgement windows. */
@SpringJUnitConfig(OutboxDeliveryIT.Config.class)
class OutboxDeliveryIT {

    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.4"))
            .withTmpFs(Map.of("/var/lib/mysql", "rw"))
            .withCommand("--default-time-zone=+00:00", "--log-bin-trust-function-creators=1");
    static {
        MYSQL.start();
    }

    @Autowired private OutboxRepository outbox;
    @Autowired private OutboxDeliveryStore store;
    @Autowired private OutboxEventPublisher publisher;
    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;

    @BeforeEach
    void cleanDedicatedOutboxAndKafka() {
        outbox.deleteAll();
        reset(kafka);
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return CompletableFuture.completedFuture(null);
        });
    }

    @Test
    void slowKafkaRunsAfterCommitAndDoesNotRetainTheMysqlRowLock() throws Exception {
        OutboxEvent event = save("key",
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01", "request-123");
        CountDownLatch sending = new CountDownLatch(1);
        CompletableFuture<SendResult<String, String>> acknowledgement = new CompletableFuture<>();
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
            ProducerRecord<String, String> record = invocation.getArgument(0);
            assertThat(record.headers().lastHeader("traceparent").value())
                    .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(record.headers().lastHeader("X-Request-Id").value())
                    .isEqualTo("request-123".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            sending.countDown();
            return acknowledgement;
        });
        try (var workers = Executors.newFixedThreadPool(2)) {
            var publishing = workers.submit(() -> new OutboxPoller(store, publisher, 10).publishPending());
            try {
                assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
                var competingTransaction = workers.submit(() -> tx.execute(status -> {
                    jdbc.execute("SET SESSION innodb_lock_wait_timeout = 2");
                    return jdbc.queryForObject("SELECT status FROM outbox_events WHERE outbox_id = ? FOR UPDATE",
                            String.class, event.getOutboxId().toString());
                }));
                assertThat(competingTransaction.get(5, TimeUnit.SECONDS)).isEqualTo("IN_PROGRESS");
                assertThat(publishing.isDone()).isFalse();
            } finally {
                acknowledgement.complete(null);
            }
            publishing.get(10, TimeUnit.SECONDS);
        }
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void ambientDatabaseTransactionIsRejectedBeforeKafka() {
        save("key");
        OutboxClaim claim = store.claimBatch(1).getFirst();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> publisher.publish(claim)))
                .isInstanceOf(IllegalTransactionStateException.class);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void failureBackoffThenSuccessPreservesTheEventContract() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String requestId = "retry-request-42";
        OutboxEvent event = save("key", traceparent, requestId);
        OutboxClaim first = store.claimBatch(1).getFirst();
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        publisher.publish(first);
        OutboxEvent failed = row(event);
        assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failed.getTraceparent()).isEqualTo(traceparent);
        assertThat(failed.getRequestId()).isEqualTo(requestId);
        assertThat(failed.getAttempts()).isEqualTo(1);
        assertThat(failed.getNextAttemptAt()).isAfter(Instant.now());
        assertThat(failed.getLeaseToken()).isNull();
        assertThat(failed.getLeaseUntil()).isNull();
        assertThat(store.claimBatch(1)).isEmpty();
        // Check the eligibility boundary exactly, using the stored MySQL precision.
        assertThat(eligibleAt(failed.getNextAttemptAt()))
                .extracting(OutboxEvent::getEventId).containsExactly(event.getEventId());
        makeRetryDue(event);
        OutboxClaim retry = store.claimBatch(1).getFirst();
        assertSameContract(first, retry);
        AtomicReference<ProducerRecord<String, String>> sent = new AtomicReference<>();
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            sent.set(invocation.getArgument(0));
            return CompletableFuture.completedFuture(null);
        });
        publisher.publish(retry);
        assertThat(sent.get().headers().lastHeader("traceparent").value())
                .isEqualTo(traceparent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(sent.get().headers().lastHeader("X-Request-Id").value())
                .isEqualTo(requestId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(event).getPublishedAt()).isNotNull();
    }

    @Test
    void crashedWorkerLeaseIsNotStolenUntilExpiryAndIsRedrivenWithANewToken() {
        OutboxEvent event = save("key");
        OutboxClaim first = store.claimBatch(1).getFirst();
        assertThat(store.claimBatch(1)).isEmpty();
        Instant expiry = row(event).getLeaseUntil();
        assertThat(eligibleAt(expiry.minusNanos(1000))).isEmpty();
        assertThat(eligibleAt(expiry)).hasSize(1);
        expire(event);
        OutboxClaim reclaimed = store.claimBatch(1).getFirst();
        assertThat(reclaimed.leaseToken()).isNotEqualTo(first.leaseToken());
        assertSameContract(first, reclaimed);
        publisher.publish(reclaimed);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void staleWorkerCannotAcknowledgeOrReleaseANewerLease() {
        OutboxEvent event = save("key");
        OutboxClaim first = store.claimBatch(1).getFirst();
        expire(event);
        OutboxClaim second = store.claimBatch(1).getFirst();
        assertThat(store.renewLease(first)).isFalse();
        assertThat(store.renewLease(second)).isTrue();
        store.markPublished(first);
        store.recordFailure(first, new IllegalStateException("broker unavailable"));
        store.releaseClaim(first);
        OutboxEvent current = row(event);
        assertThat(current.getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
        assertThat(current.getLeaseToken()).isEqualTo(second.leaseToken());
        assertThat(current.getAttempts()).isZero();
        assertThat(current.getNextAttemptAt()).isNull();
        assertThat(current.getPublishedAt()).isNull();
        publisher.publish(first);
        verify(kafka, never()).send(any(ProducerRecord.class));
        publisher.publish(second);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void legacyFailedRowsAreRecoverableWithoutResettingAttempts() {
        OutboxEvent event = save("key");
        jdbc.update("UPDATE outbox_events SET status = 'FAILED', attempts = 20 WHERE outbox_id = ?",
                event.getOutboxId().toString());
        OutboxClaim recovered = store.claimBatch(1).getFirst();
        assertThat(recovered.eventId()).isEqualTo(event.getEventId());
        publisher.publish(recovered);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(event).getAttempts()).isEqualTo(20);
    }

    @Test
    void moreThanTwentyFailuresRemainRecoverableWithCappedExponentialBackoff() {
        OutboxEvent event = save("key");
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        for (int attempt = 1; attempt <= 25; attempt++) {
            OutboxClaim claim = store.claimBatch(1).getFirst();
            Instant before = Instant.now();
            publisher.publish(claim);
            Instant after = Instant.now();
            Duration expected = Duration.ofSeconds(Math.min(300, 3L << Math.min(attempt - 1, 10)));
            OutboxEvent failed = row(event);
            assertThat(failed.getAttempts()).isEqualTo(attempt);
            assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
            assertThat(failed.getNextAttemptAt()).isBetween(before.plus(expected).minusMillis(1), after.plus(expected));
            assertThat(store.claimBatch(1)).isEmpty();
            makeRetryDue(event);
        }
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        publisher.publish(store.claimBatch(1).getFirst());
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(event).getAttempts()).isEqualTo(25);
    }

    @Test
    void terminalFailureParksImmediatelyAndReleasesItsKeyForLaterEvents() {
        OutboxEvent event = save("key");
        OutboxEvent later = save("key");
        jdbc.update("UPDATE outbox_events SET created_at = ? WHERE outbox_id = ?",
                utc(event.getCreatedAt().plusSeconds(1)), later.getOutboxId().toString());
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new TopicAuthorizationException("produce denied")));

        OutboxClaim claim = store.claimBatch(1).getFirst();
        assertThat(claim.eventId()).isEqualTo(event.getEventId());
        publisher.publish(claim);

        OutboxEvent parked = row(event);
        assertThat(parked.getStatus()).isEqualTo(OutboxStatus.PARKED);
        assertThat(parked.getAttempts()).isEqualTo(1);
        assertThat(parked.getNextAttemptAt()).isNull();
        assertThat(parked.getLeaseToken()).isNull();
        assertThat(parked.getLeaseUntil()).isNull();
        assertThat(store.claimBatch(1)).extracting(OutboxClaim::eventId).containsExactly(later.getEventId());
        verify(kafka, times(1)).send(any(ProducerRecord.class));
    }

    @Test
    void retryWindowExhaustionParksARetryableFailureAndReleasesItsKey() {
        OutboxEvent event = save("key");
        OutboxEvent later = save("key");
        jdbc.update("UPDATE outbox_events SET created_at = ? WHERE outbox_id = ?",
                utc(event.getCreatedAt().plusSeconds(1)), later.getOutboxId().toString());
        jdbc.update("UPDATE outbox_events SET first_failed_at = ?, attempts = 5 WHERE outbox_id = ?",
                utc(Instant.now().minus(Duration.ofHours(25))), event.getOutboxId().toString());
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));

        publisher.publish(store.claimBatch(1).getFirst());

        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PARKED);
        assertThat(row(event).getAttempts()).isEqualTo(6);
        assertThat(store.claimBatch(1)).extracting(OutboxClaim::eventId).containsExactly(later.getEventId());
    }

    @Test
    void hugeLegacyAttemptCountCannotOverflowOrAbandonTheEvent() {
        OutboxEvent event = save("key");
        jdbc.update("UPDATE outbox_events SET attempts = ? WHERE outbox_id = ?",
                Integer.MAX_VALUE, event.getOutboxId().toString());
        OutboxClaim claim = store.claimBatch(1).getFirst();
        store.recordFailure(claim, new IllegalStateException("broker unavailable"));
        assertThat(row(event).getAttempts()).isEqualTo(Integer.MAX_VALUE);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row(event).getNextAttemptAt()).isAfter(Instant.now().plusSeconds(299));
    }

    @Test
    void activeExpiredAndBackoffHeadsBlockOnlyTheirOwnMessageKey() {
        OutboxEvent a1 = save("K");
        OutboxEvent a2 = save("K");
        OutboxEvent b1 = save("J");
        jdbc.update("UPDATE outbox_events SET created_at = ? WHERE outbox_id = ?",
                utc(a1.getCreatedAt().plusSeconds(1)), a2.getOutboxId().toString());
        tx.executeWithoutResult(status -> outbox.findById(a1.getOutboxId()).orElseThrow()
                .deferUntil(Instant.now().plusSeconds(3600)));
        List<OutboxClaim> independent = store.claimBatch(10);
        assertThat(independent).extracting(OutboxClaim::eventId).containsExactly(b1.getEventId());
        makeRetryDue(a1);
        OutboxClaim first = store.claimBatch(10).getFirst();
        assertThat(first.eventId()).isEqualTo(a1.getEventId());
        assertThat(store.claimBatch(10)).isEmpty();
        expire(a1);
        OutboxClaim reclaimed = store.claimBatch(10).getFirst();
        assertThat(reclaimed.eventId()).isEqualTo(a1.getEventId());
        assertThat(store.claimBatch(10)).isEmpty();
        store.markPublished(reclaimed);
        assertThat(store.claimBatch(10)).extracting(OutboxClaim::eventId).containsExactly(a2.getEventId());
    }

    @Test
    void concurrentClaimersCommitDisjointLeasesWithoutLoss() throws Exception {
        for (int index = 0; index < 12; index++) {
            save("key-" + index);
        }
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return store.claimBatch(6);
            });
            var second = workers.submit(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return store.claimBatch(6);
            });
            start.countDown();
            var claims = new java.util.ArrayList<>(first.get(10, TimeUnit.SECONDS));
            claims.addAll(second.get(10, TimeUnit.SECONDS));
            claims.addAll(store.claimBatch(12));
            assertThat(claims).hasSize(12);
            assertThat(claims).extracting(OutboxClaim::outboxId).doesNotHaveDuplicates();
            for (OutboxClaim claim : claims) {
                assertThat(store.isOwned(claim)).isTrue();
                publisher.publish(claim);
            }
        }
        assertThat(outbox.findAll()).allMatch(event -> event.getStatus() == OutboxStatus.PUBLISHED);
    }

    @Test
    void skipLockedAllowsAnotherKeyToBeClaimedWhileAHeadRowIsLocked() throws Exception {
        OutboxEvent locked = save("K");
        save("J");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT status FROM outbox_events WHERE outbox_id = ? FOR UPDATE",
                        String.class, locked.getOutboxId().toString());
                holding.countDown();
                await(release);
            }));
            try {
                assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
                var second = workers.submit(() -> store.claimBatch(10));
                assertThat(second.get(5, TimeUnit.SECONDS)).extracting(OutboxClaim::messageKey).containsExactly("J");
            } finally {
                release.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
        }
        assertThat(store.claimBatch(10)).extracting(OutboxClaim::messageKey).containsExactly("K");
    }

    @Test
    void kafkaSuccessWithoutDatabaseAcknowledgementRedeliversTheSameEventId() {
        OutboxEvent event = save("key");
        OutboxClaim first = store.claimBatch(1).getFirst();
        // Kafka succeeds, but the acknowledgement transaction never runs (worker crash).
        OutboxDeliveryStore crashedStore = mock(OutboxDeliveryStore.class);
        when(crashedStore.renewLease(first)).thenAnswer(invocation -> store.renewLease(first));
        doThrow(new IllegalStateException("crash before database acknowledgement")).when(crashedStore).markPublished(first);
        assertThatThrownBy(() -> new OutboxEventPublisher(crashedStore, kafka).publish(first))
                .isInstanceOf(IllegalStateException.class);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
        expire(event);
        OutboxClaim retry = store.claimBatch(1).getFirst();
        assertSameContract(first, retry);
        publisher.publish(retry);
        verify(kafka, org.mockito.Mockito.times(2)).send(any(ProducerRecord.class));
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void failedKeyDoesNotAbortTheBatchOrAllowItsSuccessorToOvertake() {
        OutboxEvent failed = save("K");
        OutboxEvent later = save("K");
        jdbc.update("UPDATE outbox_events SET created_at = ? WHERE outbox_id = ?",
                utc(failed.getCreatedAt().plusSeconds(1)), later.getOutboxId().toString());
        OutboxEvent other = save("J");
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>argThat(record -> record != null
                && record.topic().equals(failed.getDestinationTopic())
                && record.key().equals(failed.getMessageKey()))))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        new OutboxPoller(store, publisher, 10).publishPending();
        assertThat(row(failed).getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row(later).getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row(other).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(store.claimBatch(10)).isEmpty();
    }

    @Test
    void expiredBatchSnapshotIsSkippedAndRemainsRecoverable() {
        OutboxEvent event = save("key");
        OutboxClaim delayed = store.claimBatch(1).getFirst();
        expire(event);
        assertThat(store.renewLease(delayed)).isFalse();
        publisher.publish(delayed);
        store.markPublished(delayed);
        store.recordFailure(delayed, new IllegalStateException("broker unavailable"));
        verify(kafka, never()).send(any(ProducerRecord.class));
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
        assertThat(row(event).getAttempts()).isZero();
        publisher.publish(store.claimBatch(1).getFirst());
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void queuedClaimRenewsAndCommitsItsFullLeaseBeforeKafkaSend() {
        OutboxEvent first = save("K");
        OutboxEvent queued = save("J");
        List<OutboxClaim> batch = store.claimBatch(2);
        OutboxClaim firstClaim = batch.stream().filter(claim -> claim.messageKey().equals("K")).findFirst().orElseThrow();
        OutboxClaim queuedClaim = batch.stream().filter(claim -> claim.messageKey().equals("J")).findFirst().orElseThrow();
        jdbc.update("UPDATE outbox_events SET lease_until = ? WHERE outbox_id = ?",
                utc(Instant.now().plusSeconds(30)), queued.getOutboxId().toString());
        Instant oldExpiry = row(queued).getLeaseUntil();
        publisher.publish(firstClaim);
        Instant beforeSend = Instant.now();
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>argThat(record -> record != null
                && record.topic().equals(queuedClaim.topic()) && record.key().equals("J")))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            // This separate repository transaction sees renewal only if it committed.
            OutboxEvent renewed = row(queued);
            assertThat(renewed.getLeaseUntil()).isAfter(oldExpiry).isAfter(beforeSend.plusSeconds(299));
            assertThat(renewed.getLeaseToken()).isEqualTo(queuedClaim.leaseToken());
            return CompletableFuture.completedFuture(null);
        });
        publisher.publish(queuedClaim);
        assertThat(row(first).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(queued).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void interruptedPublicationReleasesCurrentClaimWithoutFailureBackoff() throws Exception {
        OutboxEvent event = save("key");
        jdbc.update("UPDATE outbox_events SET attempts = 7 WHERE outbox_id = ?", event.getOutboxId().toString());
        makeRetryDue(event);
        OutboxClaim claim = store.claimBatch(1).getFirst();
        interruptDuringKafkaWait("key", () -> publisher.publish(claim));
        assertReleased(event, 7);
        assertThat(store.claimBatch(1)).extracting(OutboxClaim::eventId).containsExactly(claim.eventId());
    }

    @Test
    void interruptionReleasesRemainingBatchWithoutChangingAlreadyPublishedRows() throws Exception {
        OutboxEvent completed = save("A");
        OutboxEvent interrupted = save("B");
        OutboxEvent remaining = save("C");
        OutboxEvent last = save("D");
        List<OutboxEvent> batch = List.of(completed, interrupted, remaining, last);
        for (int index = 0; index < batch.size(); index++) {
            jdbc.update("UPDATE outbox_events SET created_at = ? WHERE outbox_id = ?",
                    utc(completed.getCreatedAt().plusSeconds(index)), batch.get(index).getOutboxId().toString());
        }
        interruptDuringKafkaWait("B", () -> new OutboxPoller(store, publisher, 4).publishPending());
        assertThat(row(completed).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(completed).getPublishedAt()).isNotNull();
        assertReleased(interrupted, 0);
        assertReleased(remaining, 0);
        assertReleased(last, 0);
        verify(kafka, never()).send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>argThat(
                record -> record != null && record.key().equals("C")));
        verify(kafka, never()).send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>argThat(
                record -> record != null && record.key().equals("D")));
        assertThat(store.claimBatch(4)).hasSize(3);
    }

    @Test
    void failedInterruptionCleanupLeavesClaimRecoverableByLeaseExpiry() throws Exception {
        OutboxEvent event = save("key");
        OutboxClaim claim = store.claimBatch(1).getFirst();
        OutboxDeliveryStore unavailableStore = mock(OutboxDeliveryStore.class);
        when(unavailableStore.renewLease(claim)).thenAnswer(invocation -> store.renewLease(claim));
        doThrow(new IllegalStateException("database unavailable during shutdown")).when(unavailableStore).releaseClaim(claim);
        OutboxEventPublisher interruptedPublisher = new OutboxEventPublisher(unavailableStore, kafka);
        interruptDuringKafkaWait("key", () -> interruptedPublisher.publish(claim));
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
        assertThat(row(event).getLeaseToken()).isEqualTo(claim.leaseToken());
        assertThat(row(event).getAttempts()).isZero();
        assertThat(store.claimBatch(1)).isEmpty();
        expire(event);
        OutboxClaim recovered = store.claimBatch(1).getFirst();
        assertSameContract(claim, recovered);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        publisher.publish(recovered);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    void releaseDoesNotAlterPublishedRowsOrIncrementAttempts() {
        OutboxEvent event = save("key");
        OutboxClaim claim = store.claimBatch(1).getFirst();
        publisher.publish(claim);
        Instant publishedAt = row(event).getPublishedAt();
        store.releaseClaim(claim);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(row(event).getPublishedAt()).isEqualTo(publishedAt);
        assertThat(row(event).getAttempts()).isZero();
    }

    @Test
    void leaseExpiryDuringKafkaSendCannotFinalizeReclaimedClaim() {
        OutboxEvent event = save("key");
        OutboxClaim claim = store.claimBatch(1).getFirst();
        AtomicReference<OutboxClaim> reclaimed = new AtomicReference<>();
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            expire(event);
            reclaimed.set(store.claimBatch(1).getFirst());
            return CompletableFuture.completedFuture(null);
        });
        publisher.publish(claim);
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
        assertThat(row(event).getLeaseToken()).isEqualTo(reclaimed.get().leaseToken()).isNotEqualTo(claim.leaseToken());
        assertSameContract(claim, reclaimed.get());
        doReturn(CompletableFuture.completedFuture(null)).when(kafka).send(any(ProducerRecord.class));
        publisher.publish(reclaimed.get());
        assertThat(row(event).getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        verify(kafka, org.mockito.Mockito.times(2)).send(any(ProducerRecord.class));
    }

    @Test
    void migrationRedrivesHistoricalFailuresWithoutChangingContractsOrAttempts() {
        try (var database = new MySQLContainer<>(DockerImageName.parse("mysql:8.4"))
                .withTmpFs(Map.of("/var/lib/mysql", "rw"))
                .withCommand("--log-bin-trust-function-creators=1")) {
            database.start();
            DataSource dataSource = new DriverManagerDataSource(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(dataSource).target("89").load().migrate();
            JdbcTemplate fixture = new JdbcTemplate(dataSource);
            UUID id = UUID.randomUUID();
            UUID eventId = UUID.randomUUID();
            fixture.update("""
                    INSERT INTO outbox_events (outbox_id, event_id, event_type, aggregate_type, aggregate_id,
                        destination_topic, message_key, payload, status, attempts, created_at, next_attempt_at)
                    VALUES (?, ?, 'TEST_EVENT', 'user', ?, 'test-events', 'K', '{"value":1}',
                        'FAILED', 23, CURRENT_TIMESTAMP(6), DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 1 DAY))
                    """, id.toString(), eventId.toString(), UUID.randomUUID().toString());
            Flyway.configure().dataSource(dataSource).load().migrate();
            Map<String, Object> recovered = fixture.queryForMap("SELECT * FROM outbox_events WHERE outbox_id = ?", id.toString());
            assertThat(recovered).containsEntry("event_id", eventId.toString()).containsEntry("status", "PENDING")
                    .containsEntry("attempts", 23).containsEntry("message_key", "K")
                    .containsEntry("destination_topic", "test-events").containsEntry("next_attempt_at", null)
                    .containsEntry("lease_token", null).containsEntry("lease_until", null);
            assertThat(recovered.get("payload").toString()).contains("\"value\": 1");
        }
    }

    private OutboxEvent save(String key) {
        return save(key, null, null);
    }

    private OutboxEvent save(String key, String traceparent, String requestId) {
        UUID eventId = UUID.randomUUID();
        OutboxEvent event = OutboxEvent.pending(eventId, "TEST_EVENT", "user", UUID.randomUUID(),
                "test-events", key, "{\"event_id\":\"" + eventId + "\"}");
        event.withCorrelation(traceparent, requestId);
        return outbox.saveAndFlush(event);
    }

    private List<OutboxEvent> eligibleAt(Instant instant) {
        return tx.execute(status -> outbox.takeEligible(instant, Limit.of(1)));
    }

    private OutboxEvent row(OutboxEvent event) {
        return outbox.findById(event.getOutboxId()).orElseThrow();
    }

    private void expire(OutboxEvent event) {
        jdbc.update("UPDATE outbox_events SET lease_until = ? WHERE outbox_id = ?",
                utc(Instant.now().minusSeconds(1)), event.getOutboxId().toString());
    }

    private void makeRetryDue(OutboxEvent event) {
        jdbc.update("UPDATE outbox_events SET next_attempt_at = ? WHERE outbox_id = ?",
                utc(Instant.now().minusSeconds(1)), event.getOutboxId().toString());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private void assertReleased(OutboxEvent event, int attempts) {
        OutboxEvent released = row(event);
        assertThat(released.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(released.getLeaseToken()).isNull();
        assertThat(released.getLeaseUntil()).isNull();
        assertThat(released.getNextAttemptAt()).isNull();
        assertThat(released.getPublishedAt()).isNull();
        assertThat(released.getAttempts()).isEqualTo(attempts);
    }

    private void interruptDuringKafkaWait(String key, Runnable delivery) throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        CompletableFuture<SendResult<String, String>> acknowledgement = new CompletableFuture<>();
        AtomicReference<Thread> worker = new AtomicReference<>();
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>argThat(
                record -> record != null && record.key().equals(key)))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            sending.countDown();
            return acknowledgement;
        });
        try (var workers = Executors.newSingleThreadExecutor()) {
            var result = workers.submit(() -> {
                worker.set(Thread.currentThread());
                delivery.run();
                return Thread.currentThread().isInterrupted();
            });
            try {
                assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
                worker.get().interrupt();
                assertThat(result.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                acknowledgement.complete(null);
            }
        }
    }

    private static void assertSameContract(OutboxClaim first, OutboxClaim retry) {
        assertThat(retry.outboxId()).isEqualTo(first.outboxId());
        assertThat(retry.eventId()).isEqualTo(first.eventId());
        assertThat(retry.topic()).isEqualTo(first.topic());
        assertThat(retry.messageKey()).isEqualTo(first.messageKey());
        assertThat(retry.payload()).isEqualTo(first.payload());
        assertThat(retry.traceparent()).isEqualTo(first.traceparent());
        assertThat(retry.requestId()).isEqualTo(first.requestId());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted test worker", exception);
        }
    }

    @Configuration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = OutboxRepository.class)
    @Import({OutboxDeliveryStore.class, OutboxEventPublisher.class})
    static class Config {
        @Bean
        static ConversionService conversionService() {
            return ApplicationConversionService.getSharedInstance();
        }

        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        }

        @Bean(initMethod = "migrate")
        Flyway flyway(DataSource dataSource) {
            return Flyway.configure().dataSource(dataSource).load();
        }

        @Bean
        @DependsOn("flyway")
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setPackagesToScan(OutboxEvent.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager manager) {
            return new TransactionTemplate(manager);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafkaTemplate() {
            return mock(KafkaTemplate.class);
        }
    }
}

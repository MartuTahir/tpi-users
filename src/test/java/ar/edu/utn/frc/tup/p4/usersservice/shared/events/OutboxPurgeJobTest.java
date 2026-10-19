package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OutboxPurgeLock;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The outbox purge deletes published rows older than the retention, in batches, under the lease (#9813). */
class OutboxPurgeJobTest {

    private static final Instant NOW = Instant.parse("2026-10-16T12:00:00Z");

    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final OutboxPurgeLock lock = mock(OutboxPurgeLock.class);
    private final MutableClock clock = new MutableClock(NOW);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @BeforeEach
    void leaseIsHeld() {
        when(lock.acquire(anyString())).thenReturn(true);
        when(lock.renew(anyString())).thenReturn(true);
    }

    private OutboxPurgeJob job(Duration retention, int batchSize) {
        return job(retention, batchSize, 100);
    }

    private OutboxPurgeJob job(Duration retention, int batchSize, int maxBatchesPerRun) {
        return new OutboxPurgeJob(outbox, lock,
                new OutboxPurgeProperties(true, retention, Duration.ofHours(1), batchSize, maxBatchesPerRun,
                        Duration.ofMinutes(5)),
                clock, registry);
    }

    private double purgedCount() {
        return registry.get("users.outbox.events.purged").counter().count();
    }

    @Test
    void theCutoffIsNowMinusTheRetentionAndTheBatchSizeIsPassedThrough() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(0);

        job(Duration.ofDays(2), 250).purge();

        verify(outbox).deletePublishedBefore(NOW.minus(Duration.ofDays(2)), 250);
    }

    @Test
    void keepsDeletingWhileBatchesComeBackFullAndCountsEveryRow() {
        Instant cutoff = NOW.minus(Duration.ofDays(7));
        when(outbox.deletePublishedBefore(cutoff, 2)).thenReturn(2, 2, 1);

        job(Duration.ofDays(7), 2).purge();

        // A short batch means nothing older is left: the third call is the last one.
        verify(outbox, times(3)).deletePublishedBefore(cutoff, 2);
        assertThat(purgedCount()).isEqualTo(5.0);
    }

    @Test
    void anEmptyTableStopsAfterOneStatementAndCountsNothing() {
        Instant cutoff = NOW.minus(Duration.ofDays(7));
        when(outbox.deletePublishedBefore(cutoff, 10)).thenReturn(0);

        job(Duration.ofDays(7), 10).purge();

        verify(outbox, times(1)).deletePublishedBefore(cutoff, 10);
        assertThat(purgedCount()).isZero();
    }

    @Test
    void withoutTheLeaseNothingIsDeleted() {
        when(lock.acquire(anyString())).thenReturn(false);

        job(Duration.ofDays(7), 10).purge();

        verifyNoInteractions(outbox);
        verify(lock, never()).release(anyString());
    }

    @Test
    void anUnreachableRedisSkipsTheRunWithoutDeleting() {
        when(lock.acquire(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThatCode(() -> job(Duration.ofDays(7), 10).purge()).doesNotThrowAnyException();

        verifyNoInteractions(outbox);
    }

    @Test
    void theLeaseIsRenewedBeforeEveryBatchAndReleasedByTheSameOwner() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(3, 1);

        job(Duration.ofDays(7), 3).purge();

        InOrder order = inOrder(lock, outbox);
        order.verify(lock).acquire(anyString());
        order.verify(lock).renew(anyString());
        order.verify(outbox).deletePublishedBefore(any(), anyInt());
        order.verify(lock).renew(anyString());
        order.verify(outbox).deletePublishedBefore(any(), anyInt());
        order.verify(lock).release(anyString());
    }

    @Test
    void aLostLeaseStopsTheLoopAndKeepsWhatWasAlreadyCounted() {
        when(lock.renew(anyString())).thenReturn(true, false);
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(2);

        job(Duration.ofDays(7), 2).purge();

        verify(outbox, times(1)).deletePublishedBefore(any(), anyInt());
        verify(lock).release(anyString());
        assertThat(purgedCount()).isEqualTo(2.0);
    }

    @Test
    void aDatabaseFailureIsLoggedNeverEscapesAndStillReleasesTheLease() {
        Instant cutoff = NOW.minus(Duration.ofDays(7));
        when(outbox.deletePublishedBefore(cutoff, 2)).thenReturn(2).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> job(Duration.ofDays(7), 2).purge()).doesNotThrowAnyException();

        verify(outbox, times(2)).deletePublishedBefore(cutoff, 2);
        verify(lock).release(anyString());
        assertThat(purgedCount()).isEqualTo(2.0);
    }

    @Test
    void aFailedReleaseNeverEscapesTheScheduler() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(0);
        doThrow(new IllegalStateException("redis down")).when(lock).release(anyString());

        assertThatCode(() -> job(Duration.ofDays(7), 2).purge()).doesNotThrowAnyException();
    }

    @Test
    void aRunStopsAfterMaxBatchesPerRunEvenIfTheLastBatchWasFull() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(4);

        job(Duration.ofDays(7), 4, 3).purge();

        verify(outbox, times(3)).deletePublishedBefore(any(), anyInt());
        verify(lock).release(anyString());
        assertThat(purgedCount()).isEqualTo(12.0);
    }

    @Test
    void aBatchTakingHalfTheLeaseStopsTheRun() {
        // The lease is PT5M, so a batch of 2m30s already risks outliving it.
        when(outbox.deletePublishedBefore(any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(150));
            return 2;
        });

        job(Duration.ofDays(7), 2).purge();

        verify(outbox, times(1)).deletePublishedBefore(any(), anyInt());
        verify(lock).release(anyString());
        assertThat(purgedCount()).isEqualTo(2.0);
    }

    @Test
    void aBatchJustUnderHalfTheLeaseKeepsGoing() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(149));
            return 2;
        }).thenReturn(1);

        job(Duration.ofDays(7), 2).purge();

        verify(outbox, times(2)).deletePublishedBefore(any(), anyInt());
        assertThat(purgedCount()).isEqualTo(3.0);
    }

    @Test
    void eachRunUsesAFreshOwnerToken() {
        when(outbox.deletePublishedBefore(any(), anyInt())).thenReturn(0);
        OutboxPurgeJob job = job(Duration.ofDays(7), 2);

        job.purge();
        job.purge();

        ArgumentCaptor<String> owners = ArgumentCaptor.forClass(String.class);
        verify(lock, times(2)).acquire(owners.capture());
        assertThat(owners.getAllValues()).doesNotHaveDuplicates();
    }
}

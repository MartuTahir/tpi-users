package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.WhitelistRequestExpirationLock;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationJob;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The scheduled orchestrator never performs an unlocked or unbounded cycle. */
class WhitelistRequestExpirationJobTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private WhitelistRequestExpirationLock lock;
    private WhitelistRequestExpirationService worker;
    private WhitelistRequestExpirationJob job;

    @BeforeEach
    void configureJob() {
        lock = mock(WhitelistRequestExpirationLock.class);
        worker = mock(WhitelistRequestExpirationService.class);
        var properties = new WhitelistRequestProperties(Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofMinutes(4), 2, true);
        job = new WhitelistRequestExpirationJob(lock, worker, properties, Clock.fixed(NOW, ZoneOffset.UTC));
        when(lock.acquire(anyString())).thenReturn(true);
        when(lock.renew(anyString())).thenReturn(true);
    }

    @Test
    void heldLockPreventsAllDatabaseWork() {
        when(lock.acquire(anyString())).thenReturn(false);
        job.expirePending();
        verifyNoInteractions(worker);
        verify(lock, never()).release(anyString());
    }

    @Test
    void unavailableRedisDoesNotRunAnUnlockedCycleOrEscape() {
        when(lock.acquire(anyString())).thenThrow(new IllegalStateException("Redis unavailable"));
        assertThatCode(job::expirePending).doesNotThrowAnyException();
        verifyNoInteractions(worker);
    }

    @Test
    void lostLeaseStopsBeforeProcessingAnotherRow() {
        UUID id = UUID.randomUUID();
        when(worker.findDueIds(NOW, null, 2)).thenReturn(List.of(id));
        when(lock.renew(anyString())).thenReturn(false);
        job.expirePending();
        verify(worker, never()).expire(id, NOW);
        verify(lock).release(anyString());
    }

    @Test
    void renewalExceptionStopsTheCycleReleasesTheLeaseAndAllowsRecovery() {
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID next = UUID.fromString("00000000-0000-0000-0000-000000000002");
        when(worker.findDueIds(NOW, null, 2)).thenReturn(List.of(first, next));
        when(lock.renew(anyString())).thenReturn(true)
                .thenThrow(new IllegalStateException("Redis renewal unavailable"))
                .thenReturn(true);
        assertThatCode(job::expirePending).doesNotThrowAnyException();
        verify(worker).expire(first, NOW);
        verify(worker, never()).expire(next, NOW);
        verify(lock).release(anyString());
        when(worker.findDueIds(NOW, first, 2)).thenReturn(List.of(next));
        assertThatCode(job::expirePending).doesNotThrowAnyException();
        verify(worker).expire(next, NOW);
        verify(lock, times(2)).acquire(anyString());
        verify(lock, times(2)).release(anyString());
    }

    @Test
    void failingRowDoesNotBlockTheNextCandidateAndCursorAdvances() {
        UUID failed = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        when(worker.findDueIds(NOW, null, 2)).thenReturn(List.of(failed, next));
        when(worker.expire(failed, NOW)).thenThrow(new IllegalStateException("Audit failure"));
        when(worker.findDueIds(NOW, next, 2)).thenReturn(List.of());
        job.expirePending();
        verify(worker).expire(next, NOW);
        verify(lock).release(anyString());
        job.expirePending();
        verify(worker).findDueIds(NOW, next, 2);
    }

    @Test
    void releaseFailureIsContainedSoNextExecutionCanRetry() {
        when(worker.findDueIds(NOW, null, 2)).thenReturn(List.of());
        doThrow(new IllegalStateException("Redis unavailable")).when(lock).release(anyString());
        assertThatCode(job::expirePending).doesNotThrowAnyException();
    }

    @Test
    void batchOfOneDoesNotPermanentlyStarveRowsAfterAFailure() {
        UUID failed = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID next = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var properties = new WhitelistRequestProperties(Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofMinutes(4), 1, true);
        var bounded = new WhitelistRequestExpirationJob(lock, worker, properties, Clock.fixed(NOW, ZoneOffset.UTC));
        when(worker.findDueIds(NOW, null, 1)).thenReturn(List.of(failed));
        when(worker.expire(failed, NOW)).thenThrow(new IllegalStateException("Audit failure"));
        when(worker.findDueIds(NOW, failed, 1)).thenReturn(List.of(next));
        bounded.expirePending();
        bounded.expirePending();
        verify(worker).expire(next, NOW);
    }

    @Test
    void interruptedCycleDoesNotClaimARow() {
        UUID id = UUID.randomUUID();
        when(worker.findDueIds(NOW, null, 2)).thenReturn(List.of(id));
        try {
            Thread.currentThread().interrupt();
            job.expirePending();
            verify(worker, never()).expire(eq(id), eq(NOW));
        } finally {
            Thread.interrupted();
        }
    }
}

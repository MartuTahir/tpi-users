package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** #131 - the purge deletes everything older than the retention, in batches. */
class LoginHistoryPurgeJobTest {

    private static final Instant NOW = Instant.parse("2026-10-08T12:00:00Z");

    private final LoginHistoryRepository history = mock(LoginHistoryRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private LoginHistoryPurgeJob job(Duration retention, int batchSize) {
        return new LoginHistoryPurgeJob(history,
                new LoginHistoryProperties(retention, Duration.ofHours(24), batchSize, true, false), clock);
    }

    @Test
    void deletesRowsOlderThanTheDefaultThirtyDays() {
        when(history.deleteLoggedInBefore(any(), anyInt())).thenReturn(0);

        job(Duration.ofDays(30), 1000).purge();

        verify(history).deleteLoggedInBefore(NOW.minus(Duration.ofDays(30)), 1000);
    }

    @Test
    void aConfiguredRetentionMovesTheCutoff() {
        when(history.deleteLoggedInBefore(any(), anyInt())).thenReturn(0);

        job(Duration.ofDays(7), 1000).purge();

        verify(history).deleteLoggedInBefore(NOW.minus(Duration.ofDays(7)), 1000);
    }

    @Test
    void keepsDeletingWhileBatchesComeBackFull() {
        Instant cutoff = NOW.minus(Duration.ofDays(30));
        when(history.deleteLoggedInBefore(cutoff, 2)).thenReturn(2, 2, 1);

        job(Duration.ofDays(30), 2).purge();

        // A short batch means nothing older is left: the third call is the last one.
        verify(history, times(3)).deleteLoggedInBefore(cutoff, 2);
    }

    @Test
    void aDatabaseFailureIsLoggedAndNeverEscapesTheScheduler() {
        when(history.deleteLoggedInBefore(any(), anyInt())).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> job(Duration.ofDays(30), 1000).purge()).doesNotThrowAnyException();
    }
}

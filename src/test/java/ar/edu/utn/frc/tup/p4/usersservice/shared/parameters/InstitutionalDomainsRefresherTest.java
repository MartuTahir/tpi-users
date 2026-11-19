package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The background refresh reads shared values; PAR-26 is fetched on demand by organization. */
class InstitutionalDomainsRefresherTest {
    private static final Duration REFRESH = Duration.ofMinutes(5);
    private static final TrustedDeviceProperties DEVICES = new TrustedDeviceProperties(Duration.ofDays(10), 5, 10,
            Duration.ofHours(48), Duration.ofSeconds(10), "PAR-99");
    private static final Duration MIN_GAP = Duration.ofSeconds(30);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-17T12:00:00Z"));
    private final List<Runnable> queued = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();

    private BackofficeParameterClient client;
    private ScheduledExecutorService worker;
    private TrustedDeviceLimitProvider limits;
    private DynamicParameters dynamic;
    private InstitutionalDomainsRefresher refresher;

    @BeforeEach
    void setUp() {
        client = mock(BackofficeParameterClient.class);
        worker = mock(ScheduledExecutorService.class);
        when(worker.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS))).thenAnswer(call -> {
            queued.add(call.getArgument(0));
            delays.add(call.getArgument(1));
            return null;
        });
        limits = new TrustedDeviceLimitProvider(DEVICES);
        dynamic = DynamicParametersFixture.defaults();
        refresher = new InstitutionalDomainsRefresher(client, limits, dynamic,
                new InstitutionalDomainsRefresher.Schedule(REFRESH, MIN_GAP), worker, clock);
    }

    private void runQueued() {
        List<Runnable> batch = new ArrayList<>(queued);
        queued.clear();
        batch.forEach(Runnable::run);
    }

    @Test
    void startup_reads_shared_values_and_schedules_the_periodic_read_on_its_worker() {
        when(client.fetchIntegerParameter(ParameterCatalog.JWT_REFRESH_TTL_DAYS))
                .thenReturn(Optional.of(new IntegerParameterValue(10, 2)));

        refresher.start();
        runQueued();

        assertThat(delays).containsExactly(0L);
        verify(worker).scheduleWithFixedDelay(any(Runnable.class), eq(REFRESH.toMillis()),
                eq(REFRESH.toMillis()), eq(TimeUnit.MILLISECONDS));
        assertThat(dynamic.refreshTtl()).isEqualTo(Duration.ofDays(10));
    }

    @Test
    void a_flood_of_requests_queues_a_single_read() {
        for (int i = 0; i < 100; i++) {
            refresher.requestRead();
        }
        runQueued();

        assertThat(delays).hasSize(1);
    }

    @Test
    void reads_start_at_least_the_minimum_interval_apart() {
        refresher.requestRead();
        runQueued();
        clock.advance(Duration.ofSeconds(5));
        refresher.requestRead();

        assertThat(delays).containsExactly(0L, Duration.ofSeconds(25).toMillis());
    }

    @Test
    void shared_parameter_reads_update_their_existing_caches() {
        when(client.fetchIntegerParameter(ParameterCatalog.JWT_REFRESH_TTL_DAYS))
                .thenReturn(Optional.of(new IntegerParameterValue(10, 2)));
        when(client.fetchIntegerParameter("PAR-99"))
                .thenReturn(Optional.of(new IntegerParameterValue(2, 1)));

        refresher.read();

        assertThat(dynamic.refreshTtl()).isEqualTo(Duration.ofDays(10));
        assertThat(limits.maxDevices()).isEqualTo(2);
    }

    @Test
    void stopping_shuts_the_worker_down() {
        refresher.stop();

        verify(worker).shutdownNow();
    }
}

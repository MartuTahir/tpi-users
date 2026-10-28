package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.GlobalParameterChangeListener;
import com.fasterxml.jackson.databind.json.JsonMapper;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Reads are coalesced, throttled and run on the refresher's own worker. The
 * worker is a mock that records what was scheduled, so each test runs the
 * queued reads by hand and checks the delays without sleeping.
 */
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
    private InstitutionalDomainsProvider provider;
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
        provider = new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)));
        limits = new TrustedDeviceLimitProvider(DEVICES);
        dynamic = DynamicParametersFixture.defaults();
        refresher = new InstitutionalDomainsRefresher(client, provider, limits, dynamic,
                new InstitutionalDomainsRefresher.Schedule(REFRESH, MIN_GAP), worker, clock);
    }

    private void backofficeAnswers(List<String> domains, int version) {
        when(client.fetchDomainParameter()).thenReturn(Optional.of(new ParameterValue(domains, version)));
    }

    private void runQueued() {
        List<Runnable> batch = new ArrayList<>(queued);
        queued.clear();
        batch.forEach(Runnable::run);
    }

    @Test
    void startup_reads_at_once_and_schedules_the_periodic_read_on_its_own_worker() {
        backofficeAnswers(List.of("utn.edu.ar"), 1);

        refresher.start();
        runQueued();

        assertThat(delays).containsExactly(0L);
        verify(worker).scheduleWithFixedDelay(any(Runnable.class), eq(REFRESH.toMillis()),
                eq(REFRESH.toMillis()), eq(TimeUnit.MILLISECONDS));
        assertThat(provider.domains()).containsExactly("utn.edu.ar");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void a_flood_of_requests_queues_a_single_read() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);

        for (int i = 0; i < 100; i++) {
            refresher.requestRead();
        }
        runQueued();

        assertThat(delays).hasSize(1);
        verify(client).fetchDomainParameter();
    }

    @Test
    void reads_start_at_least_the_minimum_interval_apart() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);
        refresher.requestRead();
        runQueued();

        clock.advance(Duration.ofSeconds(5));
        refresher.requestRead();

        assertThat(delays).containsExactly(0L, Duration.ofSeconds(25).toMillis());
    }

    @Test
    void a_request_during_a_read_queues_another_read_so_a_change_is_not_missed() {
        when(client.fetchDomainParameter()).thenAnswer(call -> {
            refresher.requestRead();
            return Optional.of(new ParameterValue(List.of("frc.utn.edu.ar"), 1));
        });

        refresher.requestRead();
        runQueued();

        assertThat(queued).hasSize(1);
        assertThat(delays).containsExactly(0L, MIN_GAP.toMillis());
    }

    @Test
    void a_lower_read_asks_for_its_confirming_read_without_waiting_an_interval() {
        backofficeAnswers(List.of("utn.edu.ar"), 5);
        refresher.requestRead();
        runQueued();
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);
        clock.advance(MIN_GAP);

        refresher.requestRead();
        runQueued();
        assertThat(provider.version()).isEqualTo(5);
        assertThat(queued).hasSize(1);

        clock.advance(MIN_GAP);
        runQueued();
        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void a_read_applies_the_t01_parameters_backoffice_answers_and_keeps_the_rest() {
        when(client.fetchIntegerParameter(ParameterCatalog.JWT_REFRESH_TTL_DAYS))
                .thenReturn(Optional.of(new IntegerParameterValue(10, 2)));

        refresher.requestRead();
        runQueued();

        assertThat(dynamic.refreshTtl()).isEqualTo(Duration.ofDays(10));
        assertThat(dynamic.invitationTtl()).isEqualTo(Duration.ofDays(7));
        for (String key : dynamic.keys()) {
            verify(client).fetchIntegerParameter(key);
        }
    }

    @Test
    void a_t01_value_out_of_range_never_replaces_the_launch_value() {
        when(client.fetchIntegerParameter(ParameterCatalog.JWT_REFRESH_TTL_DAYS))
                .thenReturn(Optional.of(new IntegerParameterValue(365, 2)));

        refresher.requestRead();
        runQueued();

        assertThat(dynamic.refreshTtl()).isEqualTo(Duration.ofDays(7));
        assertThat(queued).isEmpty();
    }

    @Test
    void a_failed_read_keeps_the_current_domains() {
        when(client.fetchDomainParameter()).thenReturn(Optional.empty());

        refresher.requestRead();
        runQueued();

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void a_read_picks_up_a_change_whose_event_was_lost() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);
        refresher.requestRead();
        runQueued();
        backofficeAnswers(List.of("frc.utn.edu.ar", "utn.edu.ar"), 2);
        clock.advance(REFRESH);

        refresher.requestRead();
        runQueued();

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
        assertThat(provider.version()).isEqualTo(2);
    }

    @Test
    void a_forged_event_cannot_widen_the_accepted_domains() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);
        GlobalParameterChangeListener listener = new GlobalParameterChangeListener(
                JsonMapper.builder().build(),
                new GlobalParameterContractProperties("GLOBAL_CONFIGURATION_CHANGED"),
                new BackofficeClientProperties("http://api-gateway:8080", "/api/backoffice/parameters",
                        "backoffice-service", "backoffice.parameters.read", "PAR-26", Duration.ofSeconds(3)),
                DEVICES, dynamic, refresher);

        listener.consume("""
                {"event_type":"GLOBAL_CONFIGURATION_CHANGED","producer":"tema-12-backoffice-service",
                 "payload":{"param_key":"PAR-26","value":["frc.utn.edu.ar","evil.example"],"version":999}}
                """);
        runQueued();

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar").doesNotContain("evil.example");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void stopping_shuts_the_worker_down() {
        refresher.stop();

        verify(worker).shutdownNow();
        verify(client, never()).fetchDomainParameter();
    }

    @Test
    void the_trusted_device_limit_is_read_in_the_same_cycle() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);
        when(client.fetchIntegerParameter("PAR-99")).thenReturn(Optional.of(new IntegerParameterValue(2, 1)));

        refresher.read();

        assertThat(limits.maxDevices()).isEqualTo(2);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The only path that changes the institutional domains: an authenticated read
 * of the Backoffice parameter, on startup, on every refresh interval and when
 * an event hints that the value moved. Reads run one at a time on a thread of
 * their own, so a slow Backoffice never holds the shared scheduler or the
 * Kafka consumer. Requests made while a read is queued join it, and reads are
 * at least min-read-interval apart, so a flood of hints costs Backoffice at
 * most one read per interval per instance.
 */
@SuppressWarnings("PMD.CommentSize") // The concurrency contract needs the lines.
@Component
@ConditionalOnProperty(name = "users.admin-emergency-recovery.run", havingValue = "false", matchIfMissing = true)
public class InstitutionalDomainsRefresher {

    /** Logs a refused read; never the value or the token. */
    private static final Logger LOG = LoggerFactory.getLogger(InstitutionalDomainsRefresher.class);

    /** Fetches the parameter from Backoffice. */
    private final BackofficeParameterClient client;

    /** Cache the fetched value reconciles. */
    private final InstitutionalDomainsProvider domains;

    /** DEC-56: the trusted-device limit read in the same cycle. */
    private final TrustedDeviceLimitProvider limits;

    /** The t01.* parameters Backoffice can change, read in the same cycle. */
    private final DynamicParameters dynamic;

    /** Backoffice key of the trusted-device limit; blank means it is not read. */
    private final String limitKey;

    /** Time between periodic reads. */
    private final Duration refreshInterval;

    /** Minimum time between the start of two reads. */
    private final Duration minReadInterval;

    /** The single thread every read runs on. */
    private final ScheduledExecutorService worker;

    /** Source of "now". */
    private final Clock clock;

    /** A read is queued and not yet started; new requests join it. */
    private final AtomicBoolean readQueued = new AtomicBoolean();

    /** When the last read started. */
    private volatile Instant lastRead = Instant.EPOCH;

    /**
     * @param parameterClient fetches the parameter from Backoffice
     * @param domainsProvider the cache the fetched value reconciles
     * @param limitProvider the trusted-device limit cache
     * @param dynamicParameters the t01.* parameters cache
     * @param refreshEvery time between periodic reads
     * @param minReadGap minimum time between the start of two reads
     */
    @Autowired
    public InstitutionalDomainsRefresher(BackofficeParameterClient parameterClient,
                                         InstitutionalDomainsProvider domainsProvider,
                                         TrustedDeviceLimitProvider limitProvider,
                                         DynamicParameters dynamicParameters,
                                         @Value("${users.backoffice.refresh-interval:PT5M}") Duration refreshEvery,
                                         @Value("${users.backoffice.min-read-interval:PT30S}") Duration minReadGap) {
        this(parameterClient, domainsProvider, limitProvider, dynamicParameters,
                new Schedule(refreshEvery, minReadGap),
                Executors.newSingleThreadScheduledExecutor(task -> {
                    Thread thread = new Thread(task, "backoffice-parameters");
                    thread.setDaemon(true);
                    return thread;
                }),
                Clock.systemUTC());
    }

    /**
     * @param parameterClient fetches the parameter from Backoffice
     * @param domainsProvider the cache the fetched value reconciles
     * @param limitProvider the trusted-device limit cache
     * @param dynamicParameters the t01.* parameters cache
     * @param schedule time between periodic reads and between the start of two reads
     * @param readWorker the thread the reads run on
     * @param timeSource source of "now"
     */
    InstitutionalDomainsRefresher(BackofficeParameterClient parameterClient,
                                  InstitutionalDomainsProvider domainsProvider,
                                  TrustedDeviceLimitProvider limitProvider,
                                  DynamicParameters dynamicParameters,
                                  Schedule schedule,
                                  ScheduledExecutorService readWorker, Clock timeSource) {
        this.client = parameterClient;
        this.domains = domainsProvider;
        this.limits = limitProvider;
        this.dynamic = dynamicParameters;
        this.limitKey = limitProvider.backofficeKey();
        this.refreshInterval = schedule.refreshEvery();
        this.minReadInterval = schedule.minReadGap();
        this.worker = readWorker;
        this.clock = timeSource;
    }

    /** Reads at once once the application is up, then on every interval. */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        requestRead();
        long every = refreshInterval.toMillis();
        worker.scheduleWithFixedDelay(this::requestRead, every, every, TimeUnit.MILLISECONDS);
    }

    /**
     * Asks for a read. Never blocks: it joins a read already queued, or queues
     * one no sooner than min-read-interval after the previous read started.
     */
    public void requestRead() {
        if (!readQueued.compareAndSet(false, true)) {
            return;
        }
        Instant earliest = lastRead.plus(minReadInterval);
        long delay = Math.max(0L, Duration.between(clock.instant(), earliest).toMillis());
        try {
            worker.schedule(this::read, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException exception) {
            readQueued.set(false);
            LOG.warn("BACKOFFICE_PARAMETER_READ_REJECTED reason=worker-stopped");
        }
    }

    /**
     * One read. A request made from here on queues a new read, so a change
     * published while this one is in flight is never missed. A lower version
     * asks for its confirming read right away instead of a whole interval.
     */
    synchronized void read() {
        readQueued.set(false);
        lastRead = clock.instant();
        client.fetchDomainParameter().ifPresent(value -> {
            if (domains.reconcile(value.domains(), value.version())) {
                requestRead();
            }
        });
        // DEC-56: the trusted-device limit rides the same cycle, so one hint or one tick
        // costs Backoffice at most one read per parameter.
        client.fetchIntegerParameter(limitKey).ifPresent(value -> {
            if (limits.reconcile(value)) {
                requestRead();
            }
        });
        // The t01.* parameters ride the same cycle too, one read per key.
        for (String key : dynamic.keys()) {
            client.fetchIntegerParameter(key).ifPresent(value -> {
                if (dynamic.reconcile(key, value)) {
                    requestRead();
                }
            });
        }
    }

    /**
     * How often the parameters are read.
     *
     * @param refreshEvery time between periodic reads
     * @param minReadGap minimum time between the start of two reads
     */
    record Schedule(Duration refreshEvery, Duration minReadGap) {
    }

    /** Stops the read thread. */
    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }
}

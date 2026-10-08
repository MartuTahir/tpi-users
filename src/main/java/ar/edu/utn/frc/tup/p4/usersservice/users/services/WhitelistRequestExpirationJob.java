package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.WhitelistRequestExpirationLock;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.DueRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Redis-locked orchestration with one worker transaction per row. */
@Component
@ConditionalOnProperty(prefix = "users.whitelist.requests", name = "expiration-job-enabled",
        havingValue = "true", matchIfMissing = true)
public class WhitelistRequestExpirationJob {

    /** Logger for failed cycles and rows, never for request bodies or lock tokens. */
    private static final Logger LOG = LoggerFactory.getLogger(WhitelistRequestExpirationJob.class);

    /** Shared scheduler lease. */
    private final WhitelistRequestExpirationLock lock;

    /** Transactional row worker. */
    private final WhitelistRequestExpirationService worker;

    /** Configured cycle bound. */
    private final WhitelistRequestProperties properties;

    /** Existing UTC clock. */
    private final Clock clock;

    /**
     * Last attempted request, by (expiration time, id). Rows that expire later sort after
     * it whatever their id, so the cursor never delays them; a restart safely begins at
     * the first due row.
     */
    private Optional<DueRequest> cursor = Optional.empty();

    /**
     * @param expirationLock shared scheduler lease
     * @param expirationWorker transactional row worker
     * @param requestProperties configured cycle bound
     * @param requestClock existing UTC clock
     */
    public WhitelistRequestExpirationJob(WhitelistRequestExpirationLock expirationLock,
                                         WhitelistRequestExpirationService expirationWorker,
                                         WhitelistRequestProperties requestProperties, Clock requestClock) {
        this.lock = expirationLock;
        this.worker = expirationWorker;
        this.properties = requestProperties;
        this.clock = requestClock;
    }

    /** Runs one bounded cycle only while holding the shared Redis lease. */
    @Scheduled(fixedDelayString = "${users.whitelist.requests.expiration-polling-delay:PT5M}")
    public void expirePending() {
        String owner = UUID.randomUUID().toString();
        try {
            if (!lock.acquire(owner)) {
                return;
            }
        } catch (RuntimeException failure) {
            LOG.warn("WHITELIST_EXPIRATION_LOCK_UNAVAILABLE", failure);
            return;
        }
        try {
            processDueRows(owner);
        } catch (RuntimeException failure) {
            LOG.warn("WHITELIST_EXPIRATION_CYCLE_FAILED", failure);
        } finally {
            releaseLease(owner);
        }
    }

    private void processDueRows(String owner) {
        Instant now = clock.instant();
        List<DueRequest> due = worker.findDue(now, cursor.orElse(null), properties.expirationBatchSize());
        if (due.isEmpty() && cursor.isPresent()) {
            cursor = Optional.empty();
            due = worker.findDue(now, null, properties.expirationBatchSize());
        }
        for (DueRequest request : due) {
            if (Thread.currentThread().isInterrupted() || !lock.renew(owner)) {
                return;
            }
            cursor = Optional.of(request);
            try {
                worker.expire(request.id(), now);
            } catch (RuntimeException failure) {
                LOG.warn("WHITELIST_EXPIRATION_ROW_FAILED requestId={}", request.id(), failure);
            }
        }
    }

    private void releaseLease(String owner) {
        try {
            lock.release(owner);
        } catch (RuntimeException failure) {
            LOG.warn("WHITELIST_EXPIRATION_LOCK_RELEASE_FAILED", failure);
        }
    }
}

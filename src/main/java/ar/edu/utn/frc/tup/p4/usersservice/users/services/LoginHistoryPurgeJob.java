package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * #131 - deletes logins older than the configured retention. Idempotent and in
 * short batches, so it never holds locks that a login or a history read waits on.
 * No distributed lock: two instances running at once delete the same rows.
 */
@Component
@ConditionalOnProperty(prefix = "users.login-history", name = "purge-enabled",
        havingValue = "true", matchIfMissing = true)
public class LoginHistoryPurgeJob {

    /** Logs counts and the cutoff only, never an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(LoginHistoryPurgeJob.class);

    /** Login history persistence. */
    private final LoginHistoryRepository history;

    /** Retention and batch size. */
    private final LoginHistoryProperties properties;

    /** Existing UTC clock. */
    private final Clock clock;

    /**
     * @param historyRepository login history persistence
     * @param historyProperties retention and batch size
     * @param purgeClock existing UTC clock
     */
    public LoginHistoryPurgeJob(LoginHistoryRepository historyRepository,
                                LoginHistoryProperties historyProperties, Clock purgeClock) {
        this.history = historyRepository;
        this.properties = historyProperties;
        this.clock = purgeClock;
    }

    /** Deletes every login older than the retention, one batch per statement. */
    @Scheduled(fixedDelayString = "${users.login-history.purge-interval:PT24H}")
    public void purge() {
        Instant cutoff = clock.instant().minus(properties.retention());
        int batch = properties.purgeBatchSize();
        try {
            long total = 0;
            int deleted;
            do {
                deleted = history.deleteLoggedInBefore(cutoff, batch);
                total += deleted;
            } while (deleted == batch);
            if (total > 0) {
                LOG.info("LOGIN_HISTORY_PURGED rows={} cutoff={}", total, cutoff);
            }
        } catch (RuntimeException failure) {
            // The next run retries: everything still older than the cutoff is picked up again.
            LOG.warn("LOGIN_HISTORY_PURGE_FAILED cutoff={}", cutoff, failure);
        }
    }
}

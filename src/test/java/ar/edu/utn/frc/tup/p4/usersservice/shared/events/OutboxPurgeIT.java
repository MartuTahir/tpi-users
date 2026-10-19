package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OutboxPurgeLock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The outbox purge against a real MySQL and Redis (#9813). The scheduled bean is
 * disabled in the test profile, so each test builds the job itself. The database is
 * shared with every other IT, so assertions only ever look at the rows seeded here.
 */
class OutboxPurgeIT extends AbstractIntegrationTest {

    @Autowired OutboxRepository outbox;
    @Autowired OutboxPurgeProperties properties;
    @Autowired OutboxPurgeLock lock;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;

    private final Instant now = Instant.now();
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    /** Seeds a row in the given status, created and (whatever the status) published that long ago. */
    private OutboxEvent saved(OutboxStatus status, Duration ago) {
        return savedAt(status, now.minus(ago));
    }

    /** Seeds a row in the given status, created and published at exactly that instant. */
    private OutboxEvent savedAt(OutboxStatus status, Instant instant) {
        OutboxEvent event = OutboxEvent.pending(UUID.randomUUID(), "TEST_OUTBOX_PURGE", "user", UUID.randomUUID(),
                "users.events", "purge-" + UUID.randomUUID(), "{}");
        outbox.saveAndFlush(event);
        Timestamp at = Timestamp.from(instant);
        // published_at is set even on non-published rows, so only the status predicate can protect them.
        jdbc.update("UPDATE outbox_events SET status = ?, created_at = ?, published_at = ? WHERE outbox_id = ?",
                status.name(), at, at, event.getOutboxId().toString());
        return event;
    }

    private boolean exists(OutboxEvent event) {
        return outbox.existsById(event.getOutboxId());
    }

    private OutboxPurgeJob job(OutboxPurgeProperties purgeProperties) {
        return new OutboxPurgeJob(outbox, lock, purgeProperties, clock, registry);
    }

    private OutboxPurgeProperties withBatchSize(int batchSize) {
        return new OutboxPurgeProperties(true, properties.retention(), properties.interval(), batchSize,
                properties.maxBatchesPerRun(), properties.lockTtl());
    }

    private double purgedCount() {
        return registry.get("users.outbox.events.purged").counter().count();
    }

    @Test
    void onlyPublishedRowsOlderThanTheRetentionAreDeleted() {
        OutboxEvent oldPublished = saved(OutboxStatus.PUBLISHED, Duration.ofDays(8));
        OutboxEvent recentPublished = saved(OutboxStatus.PUBLISHED, Duration.ofDays(6));
        OutboxEvent oldPending = saved(OutboxStatus.PENDING, Duration.ofDays(30));
        OutboxEvent oldClaimed = saved(OutboxStatus.IN_PROGRESS, Duration.ofDays(30));
        OutboxEvent oldFailed = saved(OutboxStatus.FAILED, Duration.ofDays(30));
        OutboxEvent oldParked = saved(OutboxStatus.PARKED, Duration.ofDays(30));

        job(properties).purge();

        assertThat(exists(oldPublished)).isFalse();
        assertThat(exists(recentPublished)).isTrue();
        assertThat(exists(oldPending)).isTrue();
        assertThat(exists(oldClaimed)).isTrue();
        assertThat(exists(oldFailed)).isTrue();
        assertThat(exists(oldParked)).isTrue();
    }

    @Test
    void aSmallBatchLoopsUntilEveryExpiredRowIsGone() {
        OutboxEvent expiredA = saved(OutboxStatus.PUBLISHED, Duration.ofDays(10));
        OutboxEvent expiredB = saved(OutboxStatus.PUBLISHED, Duration.ofDays(9));
        OutboxEvent expiredC = saved(OutboxStatus.PUBLISHED, Duration.ofDays(8));
        OutboxEvent kept = saved(OutboxStatus.PUBLISHED, Duration.ofDays(1));

        // A batch of 1 forces one DELETE per row, so the loop has to keep going.
        job(withBatchSize(1)).purge();

        assertThat(exists(expiredA)).isFalse();
        assertThat(exists(expiredB)).isFalse();
        assertThat(exists(expiredC)).isFalse();
        assertThat(exists(kept)).isTrue();
        assertThat(purgedCount()).isGreaterThanOrEqualTo(3.0);
    }

    @Test
    void whileAnotherInstanceHoldsTheLeaseNothingIsDeleted() {
        OutboxEvent expired = saved(OutboxStatus.PUBLISHED, Duration.ofDays(8));
        OutboxPurgeLock otherInstance = new OutboxPurgeLock(redis, properties);
        String otherOwner = UUID.randomUUID().toString();
        assertThat(otherInstance.acquire(otherOwner)).isTrue();
        try {
            job(properties).purge();

            assertThat(exists(expired)).isTrue();
            assertThat(purgedCount()).isZero();
        } finally {
            otherInstance.release(otherOwner);
        }

        job(properties).purge();

        assertThat(exists(expired)).isFalse();
        assertThat(purgedCount()).isGreaterThanOrEqualTo(1.0);
    }

    @Test
    void twoRunsBackToBackNeverCountTheSameRowTwice() {
        OutboxEvent expiredA = saved(OutboxStatus.PUBLISHED, Duration.ofDays(20));
        OutboxEvent expiredB = saved(OutboxStatus.PUBLISHED, Duration.ofDays(15));
        OutboxEvent kept = saved(OutboxStatus.PUBLISHED, Duration.ofHours(1));

        job(properties).purge();
        double afterFirstRun = purgedCount();
        job(properties).purge();

        assertThat(exists(expiredA)).isFalse();
        assertThat(exists(expiredB)).isFalse();
        assertThat(exists(kept)).isTrue();
        assertThat(afterFirstRun).isGreaterThanOrEqualTo(2.0);
        // The clock is fixed, so the second run has the same cutoff and nothing left to delete.
        assertThat(purgedCount()).isEqualTo(afterFirstRun);
    }

    @Test
    void rowsSharingOnePublishedAtAreAllDeletedAcrossBatches() {
        // A unique instant far older than anything other ITs seed, so the count is exact.
        Instant shared = Instant.parse("2001-01-01T00:00:00Z").plusMillis(Math.floorMod(now.toEpochMilli(), 86_400_000L));
        List<OutboxEvent> expired = IntStream.range(0, 7)
                .mapToObj(i -> savedAt(OutboxStatus.PUBLISHED, shared))
                .toList();
        OutboxEvent parked = savedAt(OutboxStatus.PARKED, shared);
        OutboxEvent recent = saved(OutboxStatus.PUBLISHED, Duration.ofHours(1));
        Clock justAfter = Clock.fixed(shared.plus(properties.retention()).plusSeconds(1), ZoneOffset.UTC);

        new OutboxPurgeJob(outbox, lock, withBatchSize(3), justAfter, registry).purge();

        assertThat(expired).noneMatch(this::exists);
        assertThat(exists(parked)).isTrue();
        assertThat(exists(recent)).isTrue();
        // Batches of 3, 3 and 1: the tie on published_at is broken by outbox_id.
        assertThat(purgedCount()).isEqualTo(7.0);
    }

    @Test
    void thePurgeDeleteWalksTheStatusPublishedIndexWithoutAFilesort() {
        // EXPLAIN the exact statement the repository runs, hint included.
        List<Map<String, Object>> plan = new NamedParameterJdbcTemplate(jdbc).queryForList(
                "EXPLAIN " + OutboxRepository.PURGE_PUBLISHED_SQL,
                Map.of("cutoff", Timestamp.from(now), "limit", 10));

        assertThat(plan).hasSize(1);
        assertThat(plan.get(0).get("key")).isEqualTo("idx_outbox_status_published");
        assertThat(String.valueOf(plan.get(0).get("Extra"))).doesNotContain("filesort");
    }

    @Test
    void thePublishedAtIndexExists() {
        Integer columns = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'outbox_events'
                  AND index_name = 'idx_outbox_status_published'
                """, Integer.class);

        // information_schema lists one row per indexed column: (status, published_at).
        assertThat(columns).isEqualTo(2);
    }
}

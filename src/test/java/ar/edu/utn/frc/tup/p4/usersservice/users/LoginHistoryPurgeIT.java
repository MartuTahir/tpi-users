package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryPurgeJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #131 - the purge against a real MySQL. The scheduled bean is disabled in the
 * test profile, so each test builds the job with the retention it needs.
 */
class LoginHistoryPurgeIT extends AbstractIntegrationTest {

    @Autowired LoginHistoryRepository history;
    @Autowired LoginHistoryProperties properties;

    private final Instant now = Instant.now();
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    private LoginHistory loginAgo(UUID userId, Duration age) {
        return history.saveAndFlush(LoginHistory.create(userId, now.minus(age), "203.0.113.7", "JUnit", "AR", "Cordoba"));
    }

    @Test
    void withTheDefaultConfigurationLoginsOlderThanThirtyDaysAreDeletedAndNewerOnesKept() {
        UUID userId = UUID.randomUUID();
        LoginHistory expired = loginAgo(userId, Duration.ofDays(31));
        LoginHistory kept = loginAgo(userId, Duration.ofDays(29));

        new LoginHistoryPurgeJob(history, properties, clock).purge();

        assertThat(history.findById(expired.getId())).isEmpty();
        assertThat(history.findById(kept.getId())).isPresent();
    }

    @Test
    void aConfiguredRetentionIsHonouredAcrossSeveralBatches() {
        UUID userId = UUID.randomUUID();
        LoginHistory expiredA = loginAgo(userId, Duration.ofDays(10));
        LoginHistory expiredB = loginAgo(userId, Duration.ofDays(9));
        LoginHistory expiredC = loginAgo(userId, Duration.ofDays(8));
        LoginHistory kept = loginAgo(userId, Duration.ofDays(6));
        // A batch of 1 forces one DELETE per row, so the loop has to keep going.
        LoginHistoryProperties sevenDays = new LoginHistoryProperties(
                Duration.ofDays(7), properties.purgeInterval(), 1, true, false);

        new LoginHistoryPurgeJob(history, sevenDays, clock).purge();

        assertThat(history.findAllById(List.of(expiredA.getId(), expiredB.getId(), expiredC.getId())))
                .isEmpty();
        assertThat(history.findById(kept.getId())).isPresent();
    }

    @Test
    void runningItAgainChangesNothing() {
        UUID userId = UUID.randomUUID();
        loginAgo(userId, Duration.ofDays(40));
        LoginHistory kept = loginAgo(userId, Duration.ofDays(1));
        LoginHistoryPurgeJob job = new LoginHistoryPurgeJob(history, properties, clock);

        job.purge();
        job.purge();

        assertThat(history.findByUserIdAndDeletedAtIsNull(userId))
                .extracting(LoginHistory::getId).containsExactly(kept.getId());
    }
}

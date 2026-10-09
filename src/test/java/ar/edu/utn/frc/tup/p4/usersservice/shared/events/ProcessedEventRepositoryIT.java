package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-13: {@code claim} must report whether THIS call inserted the event id,
 * because the invitation batch relies on that answer to make a redelivery a
 * no-op (contract rule 1). Both the sequential and concurrent cases use the
 * real MySQL database and Connector/J configuration.
 */
class ProcessedEventRepositoryIT extends AbstractIntegrationTest {

    @Autowired ProcessedEventRepository processedEvents;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void claiming_the_same_event_id_twice_is_false_the_second_time() {
        String eventId = UUID.randomUUID().toString();

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(processedEvents.claim(eventId, "TEST_EVENT")).isTrue();
            assertThat(processedEvents.claim(eventId, "TEST_EVENT")).isFalse();
        });
    }

    @Test
    void concurrent_claims_report_only_the_insert_winner() throws Exception {
        String eventId = UUID.randomUUID().toString();
        CountDownLatch snapshotsReady = new CountDownLatch(2);
        CountDownLatch startClaims = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> first = executor.submit(
                    () -> claimAfterSnapshot(eventId, snapshotsReady, startClaims));
            Future<Boolean> second = executor.submit(
                    () -> claimAfterSnapshot(eventId, snapshotsReady, startClaims));

            assertThat(snapshotsReady.await(10, TimeUnit.SECONDS)).isTrue();
            startClaims.countDown();

            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(processedEvents.findById(eventId)).isPresent();
        } finally {
            startClaims.countDown();
            executor.shutdownNow();
        }
    }

    private Boolean claimAfterSnapshot(String eventId, CountDownLatch snapshotsReady, CountDownLatch startClaims) {
        return new TransactionTemplate(transactions).execute(status -> {
            assertThat(processedEvents.findById(eventId)).isEmpty();
            snapshotsReady.countDown();
            try {
                if (!startClaims.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to start concurrent claims");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted before concurrent claim", exception);
            }
            return processedEvents.claim(eventId, "TEST_EVENT");
        });
    }
}

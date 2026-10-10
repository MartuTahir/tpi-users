package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-13: {@code claim} must report whether THIS call inserted the event id,
 * because the invitation batch relies on that answer to make a redelivery a
 * no-op (contract rule 1). Under Connector/J's default (CLIENT_FOUND_ROWS),
 * {@code ROW_COUNT()} sees the no-change {@code ON DUPLICATE KEY UPDATE} as a
 * found row, so this pins the actual contract.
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
}

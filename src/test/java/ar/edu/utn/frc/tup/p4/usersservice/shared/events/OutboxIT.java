package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEC-45b. Kafka does not take part in the MySQL transaction.
 */
class OutboxIT extends AbstractIntegrationTest {

    @Autowired AccountEventPublisher publisher;
    @Autowired OutboxRepository outbox;
    @PersistenceContext EntityManager entityManager;
    @Autowired TransactionTemplate tx;

    @Test
    @Transactional
    void publishing_writes_a_pending_row_without_publishing_to_kafka() {
        // Use a unique topic for each run and filter by it. There is ONE database
        // for all test classes and nobody cleans it between them. As soon as
        // another flow publishes an event, such as a login 2FA email or a
        // registration activation email, the outbox no longer has a single row
        // and this test would fail for an unrelated reason.
        //
        // This is the same pattern used by the second test in this class, which
        // measures a delta against `outbox.count()` instead of asserting on the
        // entire table.
        String topic = "topico.test." + UUID.randomUUID();
        UUID aggregateId = createPlatformSource().getId();
        publisher.publish(
                topic,
                aggregateId.toString(),
                "TEST_EVENT",
                1,
                "user",
                aggregateId,
                new Payload("value"));

        var pendingEvents = outbox.findAll().stream()
                .filter(event -> event.getStatus() == OutboxStatus.PENDING)
                .filter(event -> topic.equals(event.getDestinationTopic()))
                .toList();

        assertThat(pendingEvents).hasSize(1);
        assertThat(pendingEvents.getFirst().getDestinationTopic()).isEqualTo(topic);
        assertThat(pendingEvents.getFirst().getMessageKey()).isEqualTo(aggregateId.toString());
        assertThat(pendingEvents.getFirst().getPayload()).contains("\"event_type\":\"TEST_EVENT\"");
        assertThat(pendingEvents.getFirst().getPayload()).contains("\"event_version\":1");
        assertThat(pendingEvents.getFirst().getPayload()).contains("\"producer\":\"tema-01-users-service\"");
    }

    @Test
    @Transactional
    void account_events_use_snake_case_envelopes_and_payloads() throws Exception {
        UUID aggregateId = createPlatformSource().getId();
        List<Object> payloads = List.of(
                new ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService.StudentRegisteredPayload(
                        aggregateId.toString(), "S-123", "invite-1", "student@utn.edu.ar"),
                new CohortInvitationsClassifiedPayload(aggregateId, aggregateId, List.of(
                        new CohortInvitationsClassifiedPayload.ClassifiedEntryPayload(
                                aggregateId, "EXISTING", null, Instant.parse("2026-10-13T12:00:00Z"), true))),
                new CohortInvitationProgressPayload(
                        aggregateId, aggregateId, "REDEEMED", aggregateId, "S-123", Instant.parse("2026-10-06T12:05:00Z")));
        List<String> types = List.of(
                "STUDENT_REGISTERED", "COHORT_INVITATIONS_CLASSIFIED", "COHORT_INVITATION_PROGRESS");
        List<Set<String>> expectedKeys = List.of(
                Set.of("user_id", "student_number", "invitation_code", "institutional_email"),
                Set.of("batch_id", "course_cohort_id", "entries"),
                Set.of("roster_entry_id", "course_cohort_id", "step", "user_id", "student_number", "occurred_at"));
        ObjectMapper json = new ObjectMapper();
        for (int i = 0; i < payloads.size(); i++) {
            String topic = "snake-case-test." + UUID.randomUUID();
            publisher.publish(topic, aggregateId.toString(), types.get(i), 1,
                    "user", aggregateId, payloads.get(i));
            String value = outbox.findAll().stream()
                    .filter(event -> topic.equals(event.getDestinationTopic()))
                    .findFirst().orElseThrow().getPayload();
            var envelope = json.readTree(value);
            assertThat(fieldNames(envelope)).containsExactlyInAnyOrder(
                    "event_id", "event_type", "event_version", "timestamp", "producer",
                    "organization_id", "payload");
            assertThat(envelope.get("organization_id").isNull()).isTrue();
            JsonNode payload = envelope.path("payload");
            assertThat(fieldNames(payload)).containsExactlyInAnyOrderElementsOf(expectedKeys.get(i));
            assertThat(value).doesNotContain("eventId", "eventType", "eventVersion", "userId", "studentNumber",
                    "invitationCode", "institutionalEmail", "batchId", "courseCohortId", "rosterEntryId",
                    "occurredAt", "expiresAt", "mailQueued");
            if (i == 1) {
                assertThat(fieldNames(payload.path("entries").get(0)))
                        .containsExactlyInAnyOrder("roster_entry_id", "kind", "reason", "expires_at", "mail_queued");
            }
        }
    }


    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void a_rolled_back_transaction_does_not_leave_an_event() {
        long before = outbox.count();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            UUID aggregateId = createPlatformSource().getId();
            publisher.publish(
                    "test-events",
                    aggregateId.toString(),
                    "TEST_EVENT",
                    1,
                    "user",
                    aggregateId,
                    new Payload("x"));
            throw new IllegalStateException("intentional rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(outbox.count()).isEqualTo(before);
    }

    private User createPlatformSource() {
        String email = "outbox-" + UUID.randomUUID() + "@example.test";
        User source = User.createAdmin("Outbox", "Source", email, "encoded", "v1");
        entityManager.persist(source);
        entityManager.flush();
        return source;
    }

    @Test
    void a_deferred_row_holds_back_newer_rows_of_its_own_key_only() {
        UUID keyA = UUID.randomUUID();
        UUID keyB = UUID.randomUUID();
        OutboxEvent deferred = pending(keyA);
        deferred.deferUntil(Instant.now().plusSeconds(3600));
        OutboxEvent behindIt = pending(keyA);
        OutboxEvent otherKey = pending(keyB);
        tx.executeWithoutResult(status -> outbox.saveAll(List.of(deferred, behindIt, otherKey)));

        try {
            assertThat(claimable()).contains(otherKey.getEventId())
                    .doesNotContain(deferred.getEventId(), behindIt.getEventId());
        } finally {
            tx.executeWithoutResult(status -> outbox.deleteAll(List.of(deferred, behindIt, otherKey)));
        }
    }

    @Test
    void the_next_row_of_a_key_is_claimable_once_the_older_one_is_published() {
        UUID key = UUID.randomUUID();
        OutboxEvent older = pending(key);
        OutboxEvent newer = pending(key);
        tx.executeWithoutResult(status -> outbox.saveAll(List.of(older, newer)));

        try {
            List<UUID> first = claimable();
            assertThat(first).contains(older.getEventId()).doesNotContain(newer.getEventId());

            tx.executeWithoutResult(status -> {
                OutboxEvent managed = outbox.findById(older.getOutboxId()).orElseThrow();
                managed.markPublished();
            });

            assertThat(claimable()).contains(newer.getEventId());
        } finally {
            tx.executeWithoutResult(status -> outbox.deleteAll(List.of(older, newer)));
        }
    }

    @Test
    void rows_of_a_key_with_the_same_created_at_are_claimed_one_at_a_time_in_outbox_id_order() {
        UUID key = UUID.randomUUID();
        OutboxEvent first = pending(key);
        OutboxEvent second = pending(key);
        ReflectionTestUtils.setField(second, "createdAt", first.getCreatedAt());
        // MySQL orders the CHAR(36) id as text, unlike UUID.compareTo.
        OutboxEvent lower = first.getOutboxId().toString().compareTo(second.getOutboxId().toString()) < 0 ? first : second;
        OutboxEvent higher = lower == first ? second : first;
        tx.executeWithoutResult(status -> outbox.saveAll(List.of(first, second)));

        try {
            assertThat(claimable()).contains(lower.getEventId()).doesNotContain(higher.getEventId());

            tx.executeWithoutResult(status ->
                    outbox.findById(lower.getOutboxId()).orElseThrow().deferUntil(Instant.now().plusSeconds(3600)));
            assertThat(claimable()).doesNotContain(lower.getEventId(), higher.getEventId());

            tx.executeWithoutResult(status -> outbox.findById(lower.getOutboxId()).orElseThrow().markPublished());
            assertThat(claimable()).contains(higher.getEventId());
        } finally {
            tx.executeWithoutResult(status -> outbox.deleteAll(List.of(first, second)));
        }
    }

    @Test
    void a_second_poller_cannot_claim_the_newer_row_of_a_key_while_the_first_holds_the_older_one()
            throws Exception {
        UUID key = UUID.randomUUID();
        OutboxEvent first = pending(key);
        OutboxEvent second = pending(key);
        ReflectionTestUtils.setField(second, "createdAt", first.getCreatedAt());
        // MySQL orders the CHAR(36) id as text, unlike UUID.compareTo.
        OutboxEvent lower = first.getOutboxId().toString().compareTo(second.getOutboxId().toString()) < 0 ? first : second;
        OutboxEvent higher = lower == first ? second : first;
        OutboxEvent otherKey = pending(UUID.randomUUID());
        tx.executeWithoutResult(status -> outbox.saveAll(List.of(first, second, otherKey)));
        Set<UUID> mine = Set.of(first.getEventId(), second.getEventId(), otherKey.getEventId());

        CountDownLatch pollerAHolds = new CountDownLatch(1);
        CountDownLatch pollerBDone = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<UUID>> pollerA = pool.submit(() -> tx.execute(status -> {
                List<UUID> claimed = claimedIn(mine);
                pollerAHolds.countDown();
                await(pollerBDone);
                return claimed;
            }));
            assertThat(pollerAHolds.await(30, TimeUnit.SECONDS)).isTrue();

            // B runs while A still owns the locks: with SKIP LOCKED it returns at once, without it it blocks.
            Future<List<UUID>> pollerB = pool.submit(() -> tx.execute(status -> claimedIn(mine)));
            List<UUID> claimedByB = pollerB.get(10, TimeUnit.SECONDS);
            pollerBDone.countDown();

            assertThat(pollerA.get(30, TimeUnit.SECONDS))
                    .containsExactlyInAnyOrder(lower.getEventId(), otherKey.getEventId());
            assertThat(claimedByB).isEmpty();
        } finally {
            pollerBDone.countDown();
            pool.shutdownNow();
            tx.executeWithoutResult(status -> outbox.deleteAll(List.of(first, second, otherKey)));
        }
    }

    private List<UUID> claimedIn(Set<UUID> ids) {
        return outbox.takeEligible(Instant.now(), Limit.of(1000)).stream()
                .map(OutboxEvent::getEventId).filter(ids::contains).toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch not released in time");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private List<UUID> claimable() {
        return tx.execute(status -> outbox
                .takeEligible(Instant.now(), Limit.of(1000)).stream()
                .map(OutboxEvent::getEventId).toList());
    }

    private static OutboxEvent pending(UUID userId) {
        try {
            Thread.sleep(5);   // distinct created_at inside one key
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return OutboxEvent.pending(UUID.randomUUID(), "TEST_EVENT", "user", userId,
                "test-events", userId.toString(), "{}");
    }

    record Payload(String value) {
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.InvitationRedeemService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxDeliveryStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxPoller;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * P-E end to end with a real broker: E1 is published to {@code courses.events},
 * a real consumer reads it and the listener classifies it; the outbox poller
 * then delivers E2 and the E4 mail, and a redeem completes the session and
 * delivers E3 REDEEMED. The listener container stays stopped (the base class
 * disables auto-start), so the record read from Kafka is handed to the listener
 * directly, the same convention {@code CourseValidationListenerIT} uses. The
 * scheduled poller is disabled by the base test properties, and this test
 * drains shared outbox rows until its target event is published.
 */
class InvitationEndToEndIT extends AbstractIntegrationTest {

    private static final String PRODUCER = "tema-02-cursos-matricula";
    private static final String GOOD_CODE = "PROG4-2026";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafkaServers(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired CohortInvitationListener listener;
    @Autowired InvitationRedeemService redeemService;
    @Autowired OutboxRepository outbox;
    @Autowired OutboxDeliveryStore deliveryStore;
    @Autowired UserRepository repo;
    @Autowired ObjectMapper mapper;
    @MockitoBean CourseRosterClient roster;

    @BeforeEach
    void resolveCoursesOriginFromItsResponse() {
        when(roster.resolveRequestOrganization(any(), any())).thenAnswer(invocation -> {
            UUID reported = invocation.getArgument(0);
            UUID requested = invocation.getArgument(1);
            return reported != null ? reported : TUP_ID.equals(requested) ? TUP_ID : null;
        });
    }

    @Test
    void an_E1_becomes_E2_and_E4_on_the_broker_and_a_redeem_becomes_E3_REDEEMED() throws Exception {
        String existingEmail = "e2e-existing-" + UUID.randomUUID() + "@utn.edu.ar";
        String newEmail = "e2e-new-" + UUID.randomUUID() + "@utn.edu.ar";
        User existing = User.createForOrganization(TUP_ID, "Ana", "Perez", existingEmail,
                "$2a$12$h", Role.STUDENT, "v1");
        existing.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(existing);
        UUID cohort = UUID.randomUUID();
        UUID existingEntry = UUID.randomUUID();
        UUID newEntry = UUID.randomUUID();
        String envelope = """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"%s",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                           "link_ttl_seconds":604800,"resend":false,"entries":[
                             {"roster_entry_id":"%s","email":"%s"},
                             {"roster_entry_id":"%s","email":"%s"}]}}
               """.formatted(UUID.randomUUID(), PRODUCER, UUID.randomUUID(), cohort,
                existingEntry, existingEmail, newEntry, newEmail);

        try (KafkaConsumer<String, String> courses = consumer("e2e-courses-")) {
            publish("courses.events", cohort.toString(), envelope).get(10, java.util.concurrent.TimeUnit.SECONDS);
            courses.subscribe(List.of("courses.events"));
            ConsumerRecord<String, String> record = pollOneFor(courses, cohort.toString());

            listener.consume(record.value());
        }

        publishPendingEventsUntil(List.of(
                new EventTarget(cohort, "COHORT_INVITATIONS_CLASSIFIED"),
                new EventTarget(newEntry, "EMAIL_COURSE_INVITATION_NEW"),
                new EventTarget(existingEntry, "EMAIL_COURSE_INVITATION_EXISTING")));
        assertThat(outbox.findAll())
                .as("E2 must exist and be published before the consumer waits")
                .filteredOn(e -> "COHORT_INVITATIONS_CLASSIFIED".equals(e.getEventType())
                        && cohort.equals(e.getAggregateId()))
                .isNotEmpty()
                .allSatisfy(e -> assertThat(e.getStatus().name()).isEqualTo("PUBLISHED"));
        List<ConsumerRecord<String, String>> outbound;
        try (KafkaConsumer<String, String> users = consumer("e2e-users-")) {
            users.subscribe(List.of("users.events", "notifications.events"));
            outbound = pollUntil(users, cohort.toString(), "COHORT_INVITATIONS_CLASSIFIED");
        }

        JsonNode classified = envelope(outbound, cohort.toString(), "COHORT_INVITATIONS_CLASSIFIED")
                .get("payload");
        assertThat(classified.get("entries")).hasSize(2);
        JsonNode newMail = envelope(outbound, newEntry.toString(), "EMAIL_COURSE_INVITATION_NEW")
                .get("payload");
        assertThat(newMail.get("to").asText()).isEqualTo(newEmail);
        assertThat(newMail.get("correlation_id").asText()).isEqualTo(newEntry.toString());
        JsonNode existingMail = envelope(outbound, existingEntry.toString(),
                "EMAIL_COURSE_INVITATION_EXISTING").get("payload");
        assertThat(existingMail.get("to").asText()).isEqualTo(existingEmail);
        String token = linkToken(existingMail);

        when(roster.checkScoped(GOOD_CODE, existingEmail, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID));
        MockHttpServletResponse response = new MockHttpServletResponse();
        redeemService.redeem(token, GOOD_CODE, TUP_ID, ClientContext.NONE, response);

        assertThat(response.getHeaders("Set-Cookie")).isNotEmpty();
        publishPendingEventsUntil(List.of(new EventTarget(cohort, "COHORT_INVITATION_PROGRESS")));
        try (KafkaConsumer<String, String> users = consumer("e2e-redeem-")) {
            users.subscribe(List.of("users.events"));
            List<ConsumerRecord<String, String>> after = pollUntil(users, cohort.toString(),
                    "COHORT_INVITATION_PROGRESS");
            JsonNode progress = envelope(after, cohort.toString(), "COHORT_INVITATION_PROGRESS")
                    .get("payload");
            assertThat(progress.get("step").asText()).isEqualTo("REDEEMED");
            assertThat(progress.get("user_id").asText()).isEqualTo(existing.getId().toString());
            assertThat(progress.get("roster_entry_id").asText()).isEqualTo(existingEntry.toString());
        }
    }

    private String linkToken(JsonNode mail) {
        String link = mail.get("variables").get("enlace").asText();
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    private java.util.concurrent.CompletableFuture<org.springframework.kafka.support.SendResult<String, String>>
            publish(String topic, String key, String value) {
        return template().send(topic, key, value);
    }

    private KafkaTemplate<String, String> template() {
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.of(
                "bootstrap.servers", KAFKA.getBootstrapServers(),
                "key.serializer", StringSerializer.class,
                "value.serializer", StringSerializer.class)));
    }

    private void publishPendingEventsUntil(List<EventTarget> targets) {
        OutboxPoller poller = new OutboxPoller(
                deliveryStore, new OutboxEventPublisher(deliveryStore, template()), 10);
        long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        while (System.nanoTime() < deadline) {
            poller.publishPending();
            List<OutboxEvent> events = outbox.findAll();
            boolean published = targets.stream().allMatch(target -> events.stream()
                    .anyMatch(event -> target.aggregateId().equals(event.getAggregateId())
                            && target.eventType().equals(event.getEventType())
                            && event.getStatus() == OutboxStatus.PUBLISHED));
            if (published) {
                return;
            }
        }
        throw new AssertionError("Outbox events " + targets + " were not published");
    }

    private record EventTarget(UUID aggregateId, String eventType) {
    }

    private KafkaConsumer<String, String> consumer(String groupPrefix) {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, groupPrefix + UUID.randomUUID());
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        return new KafkaConsumer<>(properties);
    }

    private ConsumerRecord<String, String> pollOneFor(KafkaConsumer<String, String> consumer, String key) {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(20).toMillis();
        while (System.currentTimeMillis() < deadline) {
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(1))) {
                if (key.equals(record.key())) {
                    return record;
                }
            }
        }
        throw new AssertionError("No record for key " + key + " arrived on courses.events");
    }

    private List<ConsumerRecord<String, String>> pollUntil(KafkaConsumer<String, String> consumer,
                                                           String key, String eventType) throws Exception {
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(20).toMillis();
        while (System.currentTimeMillis() < deadline && find(records, key, eventType) == null) {
            consumer.poll(Duration.ofSeconds(1)).forEach(records::add);
        }
        assertThat(find(records, key, eventType)).as("event %s for key %s", eventType, key).isNotNull();
        return records;
    }

    private ConsumerRecord<String, String> find(List<ConsumerRecord<String, String>> records,
                                                String key, String eventType) throws Exception {
        for (ConsumerRecord<String, String> record : records) {
            if (key.equals(record.key()) && eventType.equals(eventTypeOf(record))) {
                return record;
            }
        }
        return null;
    }

    /**
     * Reads the event type of either wire: Cursos' events (E2/E3) stay
     * camelCase and the mail requests (E4) travel snake_case.
     */
    private String eventTypeOf(ConsumerRecord<String, String> record) throws Exception {
        JsonNode envelope = mapper.readTree(record.value());
        return envelope.has("event_type")
                ? envelope.path("event_type").asText()
                : envelope.path("event_type").asText();
    }

    private JsonNode envelope(List<ConsumerRecord<String, String>> records, String key,
                              String eventType) throws Exception {
        return mapper.readTree(find(records, key, eventType).value());
    }
}

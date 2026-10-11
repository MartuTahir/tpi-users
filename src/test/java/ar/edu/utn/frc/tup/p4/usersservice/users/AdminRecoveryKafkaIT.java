package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxDeliveryStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxPoller;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminRecoveryCommand;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** RF-ROL-04 - break-glass records reach Kafka through the outbox poller. */
class AdminRecoveryKafkaIT extends AbstractIntegrationTest {

    private static final String SECRET = "the-installation-secret";
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void secretHash(DynamicPropertyRegistry registry) {
        registry.add("users.breakglass.secret-hash",
                () -> new BCryptPasswordEncoder(4).encode(SECRET));
    }

    @Autowired private AdminRecoveryCommand command;
    @Autowired private UserRepository users;
    @Autowired private OutboxDeliveryStore deliveryStore;
    @Autowired private ObjectMapper mapper;

    @Test
    void recoveryEventsArePublishedToKafka() throws Exception {
        String existingEmail = "kafka-admin-" + UUID.randomUUID() + "@utn.edu.ar";
        String recoveredEmail = "kafka-recovery-" + UUID.randomUUID() + "@utn.edu.ar";
        User existing = users.saveAndFlush(User.createAdmin(
                "Existing", "Admin", existingEmail, "encoded-password", "v1"));

        try (KafkaConsumer<String, String> consumer = consumer()) {
            consumer.subscribe(List.of("identity.audit.events", "notifications.events"));
            waitForAssignment(consumer);

            UUID recoveredId = command.recover(
                    SECRET, "Recovery", "Admin", recoveredEmail, "validpassword1");
            publishPendingEvents();

            List<ConsumerRecord<String, String>> records = pollUntil(consumer, recoveredId, existing.getId());
            JsonNode recovery = envelope(records, recoveredId, "ADMIN_BREAKGLASS_RECOVERY");
            JsonNode alert = envelope(records, existing.getId(), "EMAIL_BREAKGLASS_ALERT");

            assertThat(recovery.get("payload").get("email").asText()).isEqualTo(recoveredEmail);
            assertThat(alert.get("payload").get("to").asText()).isEqualTo(existingEmail);
            assertThat(alert.get("payload").get("variables").get("adminId").asText())
                    .isEqualTo(recoveredId.toString());
        }
    }

    private void publishPendingEvents() {
        KafkaTemplate<String, String> kafka = new KafkaTemplate<>(
                new DefaultKafkaProducerFactory<>(Map.of(
                        "bootstrap.servers", KAFKA.getBootstrapServers(),
                        "key.serializer", StringSerializer.class,
                        "value.serializer", StringSerializer.class)));
        OutboxPoller poller = new OutboxPoller(deliveryStore,
                new OutboxEventPublisher(deliveryStore, kafka), 100);
        try {
            for (int attempt = 0; attempt < 20; attempt++) {
                poller.publishPending();
            }
        } finally {
            kafka.destroy();
        }
    }

    private KafkaConsumer<String, String> consumer() {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, "breakglass-" + UUID.randomUUID());
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        return new KafkaConsumer<>(properties);
    }

    private void waitForAssignment(KafkaConsumer<String, String> consumer) {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(10).toMillis();
        while (consumer.assignment().isEmpty() && System.currentTimeMillis() < deadline) {
            consumer.poll(Duration.ofMillis(200));
        }
        assertThat(consumer.assignment()).isNotEmpty();
        consumer.seekToEnd(consumer.assignment());
        consumer.poll(Duration.ofMillis(200));
    }

    private List<ConsumerRecord<String, String>> pollUntil(
            KafkaConsumer<String, String> consumer, UUID recoveredId, UUID existingId) throws Exception {
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(20).toMillis();
        while (System.currentTimeMillis() < deadline
                && (find(records, recoveredId, "ADMIN_BREAKGLASS_RECOVERY") == null
                || find(records, existingId, "EMAIL_BREAKGLASS_ALERT") == null)) {
            consumer.poll(Duration.ofSeconds(1)).forEach(records::add);
        }
        assertThat(find(records, recoveredId, "ADMIN_BREAKGLASS_RECOVERY")).isNotNull();
        assertThat(find(records, existingId, "EMAIL_BREAKGLASS_ALERT")).isNotNull();
        return records;
    }

    private JsonNode envelope(
            List<ConsumerRecord<String, String>> records, UUID messageKey, String eventType) throws Exception {
        ConsumerRecord<String, String> record = find(records, messageKey, eventType);
        assertThat(record).isNotNull();
        assertThat(record.key()).isEqualTo(messageKey.toString());
        return mapper.readTree(record.value());
    }

    private ConsumerRecord<String, String> find(
            List<ConsumerRecord<String, String>> records, UUID messageKey, String eventType) throws Exception {
        for (ConsumerRecord<String, String> record : records) {
            if (messageKey.toString().equals(record.key())
                    && eventType.equals(eventTypeOf(record))) {
                return record;
            }
        }
        return null;
    }

    /**
     * Reads the event type of either wire: audit events stay camelCase and the
     * break-glass mail request travels snake_case (tpi-notifications reads the
     * topic with Jackson SNAKE_CASE).
     */
    private String eventTypeOf(ConsumerRecord<String, String> record) throws Exception {
        JsonNode envelope = mapper.readTree(record.value());
        return envelope.has("event_type")
                ? envelope.path("event_type").asText()
                : envelope.path("event_type").asText();
    }
}

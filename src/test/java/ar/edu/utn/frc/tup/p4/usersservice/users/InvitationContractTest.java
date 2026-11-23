package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationProgressPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsClassifiedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden fixtures shared with the other teams. E1/E2/E3 pin the snake_case
 * Kafka payload shape; the E4 mail request pins the snake_case wire
 * tpi-notifications reads with its global Jackson {@code SNAKE_CASE} strategy.
 */
class InvitationContractTest {

    private static final ObjectMapper CAMEL = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    /** Mirrors the wire mapper used by account events. */
    private static final ObjectMapper KAFKA = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    /** Mirrors the Boot mapper of tpi-notifications for notifications.events. */
    private static final ObjectMapper NOTIFICATIONS = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private static final TypeReference<EventEnvelope<NotificationEventPublisher.MailRequestedPayload>>
            MAIL_ENVELOPE = new TypeReference<>() { };

    private JsonNode fixture(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return CAMEL.readTree(in);
        }
    }

    @Test
    void the_E1_fixture_binds_to_our_request_record() throws Exception {
        JsonNode root = fixture("cohort-invitations-requested.json");

        CohortInvitationsRequestedPayload batch =
                KAFKA.treeToValue(root.get("payload"), CohortInvitationsRequestedPayload.class);

        assertThat(root.get("producer").asText()).isEqualTo("tema-02-cursos-matricula");
        assertThat(batch.batchId()).isEqualTo(UUID.fromString("b1a2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c"));
        assertThat(batch.courseName()).isEqualTo("Programacion IV");
        assertThat(batch.organizationId()).isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000001"));
        assertThat(batch.linkTtlSeconds()).isEqualTo(604800);
        assertThat(batch.resend()).isFalse();
        assertThat(batch.entries()).hasSize(2);
        assertThat(batch.entries().get(0).email()).isEqualTo("ana@utn.edu.ar");
    }

    @Test
    void the_E2_fixture_binds_to_our_classified_record_and_serializes_back_the_same_shape() throws Exception {
        JsonNode payload = fixture("cohort-invitations-classified.json").get("payload");

        CohortInvitationsClassifiedPayload classified =
                KAFKA.treeToValue(payload, CohortInvitationsClassifiedPayload.class);
        JsonNode serialized = KAFKA.readTree(KAFKA.writeValueAsString(classified));

        assertThat(classified.entries()).hasSize(3);
        assertThat(classified.entries().get(2).kind()).isEqualTo("SKIPPED");
        assertThat(classified.entries().get(2).reason()).isEqualTo("NOT_A_STUDENT");
        assertThat(classified.entries().get(2).expiresAt()).isNull();
        assertThat(classified.entries().get(0).mailQueued()).isFalse();
        assertThat(classified.entries().get(1).mailQueued()).isTrue();
        assertThat(classified.entries().get(2).mailQueued()).isNull();
        assertThat(serialized).isEqualTo(payload);
    }

    @Test
    void the_E3_fixture_binds_to_our_progress_record() throws Exception {
        JsonNode payload = fixture("cohort-invitation-progress.json").get("payload");

        CohortInvitationProgressPayload progress =
                KAFKA.treeToValue(payload, CohortInvitationProgressPayload.class);

        assertThat(progress.step()).isEqualTo("REDEEMED");
        assertThat(progress.userId()).isNotNull();
        assertThat(progress.studentNumber()).isEqualTo("12345");
        assertThat(progress.rosterEntryId()).isEqualTo(
                UUID.fromString("11111111-2222-3333-4444-555555555555"));
    }

    @Test
    void the_E4_fixture_is_read_by_the_snake_case_mapper_tpi_notifications_uses() throws Exception {
        // This is MailEventConsumer.read: a camelCase envelope would bind a null
        // eventId and the mail would be dead-lettered without being sent.
        JsonNode root = fixture("cohort-invitation-mail-requested.json");

        EventEnvelope<NotificationEventPublisher.MailRequestedPayload> envelope =
                NOTIFICATIONS.readValue(root.toString(), MAIL_ENVELOPE);

        assertThat(envelope.eventId()).isEqualTo(UUID.fromString("d4e5f6a7-b8c9-4d0e-9f1a-2b3c4d5e6f70"));
        assertThat(envelope.eventType()).isEqualTo("EMAIL_COURSE_INVITATION_NEW");
        assertThat(envelope.eventVersion()).isEqualTo(1);
        assertThat(envelope.producer()).isEqualTo("tema-01-users-service");
        assertThat(envelope.payload().to()).isEqualTo("bruno@utn.edu.ar");
        assertThat(envelope.payload().correlationId())
                .isEqualTo("66666666-7777-8888-9999-000000000000");
        assertThat(envelope.payload().variables()).containsEntry("materia", "Programacion IV");
    }

    @Test
    void the_E4_fixture_uses_exactly_the_snake_case_keys() throws Exception {
        JsonNode root = fixture("cohort-invitation-mail-requested.json");

        java.util.List<String> keys = new java.util.ArrayList<>();
        root.fieldNames().forEachRemaining(keys::add);
        java.util.List<String> payloadKeys = new java.util.ArrayList<>();
        root.get("payload").fieldNames().forEachRemaining(payloadKeys::add);

        assertThat(keys).containsExactlyInAnyOrder(
                "event_id", "event_type", "event_version", "timestamp", "producer",
                "organization_id", "payload");
        assertThat(payloadKeys).containsExactlyInAnyOrder("to", "variables", "correlation_id");
        assertThat(root.toString())
                .doesNotContain("eventId", "eventType", "eventVersion", "correlationId");
    }

    @Test
    void the_Cursos_payloads_use_snake_case() throws Exception {
        JsonNode classified = KAFKA.readTree(KAFKA.writeValueAsString(
                KAFKA.treeToValue(fixture("cohort-invitations-classified.json").get("payload"),
                        CohortInvitationsClassifiedPayload.class)));

        assertThat(classified.toString())
                .contains("roster_entry_id").contains("expires_at").contains("mail_queued")
                .doesNotContain("rosterEntryId").doesNotContain("expiresAt").doesNotContain("mailQueued");
    }
}

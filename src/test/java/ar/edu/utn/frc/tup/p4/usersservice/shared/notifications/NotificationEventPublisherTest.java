package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

/**
 * Pins the wire of {@code notifications.events}: every mail request must be
 * readable by tpi-notifications' {@code MailEventConsumer}, which deserializes
 * the envelope with a Jackson {@code SNAKE_CASE} mapper and dead-letters a
 * null {@code eventId}.
 */
@ExtendWith(MockitoExtension.class)
class NotificationEventPublisherTest {

    /** Mirrors what the Boot mapper of tpi-notifications does with the topic. */
    private static final ObjectMapper NOTIFICATIONS_MIRROR = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private static final TypeReference<EventEnvelope<NotificationEventPublisher.MailRequestedPayload>>
            MAIL_ENVELOPE = new TypeReference<>() { };

    @Mock AccountEventPublisher outbox;
    @Captor ArgumentCaptor<EventEnvelope<?>> envelopeCaptor;
    @Captor ArgumentCaptor<String> jsonCaptor;

    private NotificationEventPublisher publisher() {
        return new NotificationEventPublisher(outbox, new KafkaTopicsProperties(
                "users.events", "notifications.events", "identity.audit.events", "courses.events"),
                new NotificationEventWire());
    }

    @Test
    void mail_requests_are_written_in_the_snake_case_wire_tpi_notifications_reads() throws Exception {
        UUID entryId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();

        publisher().send(EmailType.COURSE_INVITATION_NEW, "roster-entry", entryId, organizationId,
                entryId.toString(),
                "ana@frc.utn.edu.ar", Map.of(
                        "materia", "Programacion IV",
                        "enlace", "https://app.tpi.utn.frc/invitation#token=fake",
                        "vence_en_horas", 168L));

        verify(outbox).publishSerialized(eq("notifications.events"), eq(entryId.toString()),
                envelopeCaptor.capture(), eq("roster-entry"), eq(entryId), jsonCaptor.capture());

        EventEnvelope<?> envelope = envelopeCaptor.getValue();
        String json = jsonCaptor.getValue();

        JsonNode root = NOTIFICATIONS_MIRROR.readTree(json);
        assertThat(root.path("event_id").asText()).isEqualTo(envelope.eventId().toString());
        assertThat(root.path("event_type").asText()).isEqualTo("EMAIL_COURSE_INVITATION_NEW");
        assertThat(root.path("event_version").asInt()).isEqualTo(1);
        assertThat(root.path("organization_id").asText()).isEqualTo(organizationId.toString());
        assertThat(root.path("timestamp").isTextual())
                .as("an ISO-8601 string, not a numeric date")
                .isTrue();
        assertThat(root.path("payload").path("correlation_id").asText()).isEqualTo(entryId.toString());
        assertThat(json).doesNotContain("eventId", "eventType", "eventVersion", "correlationId");
        assertThat(root.path("payload").path("variables").path("vence_en_horas").isNumber())
                .as("the contract defines vence_en_horas as a JSON number")
                .isTrue();

        // The notifications-side read: a null eventId would be dead-lettered.
        EventEnvelope<NotificationEventPublisher.MailRequestedPayload> parsed =
                NOTIFICATIONS_MIRROR.readValue(json, MAIL_ENVELOPE);
        assertThat(parsed.eventId()).isEqualTo(envelope.eventId());
        assertThat(parsed.payload().to()).isEqualTo("ana@frc.utn.edu.ar");
        assertThat(parsed.payload().correlationId()).isEqualTo(entryId.toString());
    }

    @Test
    void a_mail_without_a_correlation_id_omits_the_key_instead_of_writing_null() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        when(outbox.userOrganization(userId)).thenReturn(organizationId);

        publisher().send(EmailType.TWO_FACTOR_CODE, userId, "ana@frc.utn.edu.ar",
                Map.of("firstNames", "Ana", "code", "123456"));

        verify(outbox).publishSerialized(eq("notifications.events"), eq(userId.toString()),
                envelopeCaptor.capture(), eq("user"), eq(userId), jsonCaptor.capture());

        String json = jsonCaptor.getValue();

        assertThat(json).doesNotContain("correlation_id");
        EventEnvelope<NotificationEventPublisher.MailRequestedPayload> parsed =
                NOTIFICATIONS_MIRROR.readValue(json, MAIL_ENVELOPE);
        assertThat(parsed.payload().correlationId()).isNull();
        assertThat(parsed.organizationId()).isEqualTo(organizationId);
    }
}

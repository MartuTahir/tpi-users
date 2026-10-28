package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountEventPublisherTest {

    private static final ObjectMapper WRITER = JsonMapper.builder().addModule(new JavaTimeModule()).build();

    @Test
    void writesOrganizationAndCorrelationFromThePersistedSourceContext() throws Exception {
        OutboxRepository outbox = mock(OutboxRepository.class);
        UserRepository users = mock(UserRepository.class);
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        User source = mock(User.class);
        when(users.findById(userId)).thenReturn(Optional.of(source));
        when(source.getOrganizationId()).thenReturn(organizationId);
        AccountEventPublisher publisher = new AccountEventPublisher(outbox, WRITER, users);
        MDC.put("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MDC.put("requestId", "request-123");

        try {
            publisher.publish("users.events", userId.toString(), "PROFILE_COMPLETED", 1,
                    "user", userId, Map.of("user_id", userId.toString()));
        } finally {
            MDC.clear();
        }

        ArgumentCaptor<OutboxEvent> eventCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(eventCaptor.capture());
        OutboxEvent event = eventCaptor.getValue();
        JsonNode envelope = WRITER.readTree(event.getPayload());
        assertThat(envelope.path("organization_id").asText()).isEqualTo(organizationId.toString());
        assertThat(envelope.path("event_version").asInt()).isEqualTo(1);
        assertThat(envelope.has("traceparent")).isFalse();
        assertThat(envelope.has("request_id")).isFalse();
        assertThat(event.getTraceparent())
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(event.getRequestId()).isEqualTo("request-123");
    }

    @Test
    void platformUserEventsKeepANullOrganization() throws Exception {
        OutboxRepository outbox = mock(OutboxRepository.class);
        UserRepository users = mock(UserRepository.class);
        UUID userId = UUID.randomUUID();
        User source = mock(User.class);
        when(users.findById(userId)).thenReturn(Optional.of(source));
        when(source.getOrganizationId()).thenReturn(null);
        AccountEventPublisher publisher = new AccountEventPublisher(outbox, WRITER, users);

        publisher.publish("identity.audit.events", userId.toString(), "ADMIN_BOOTSTRAP_CREATED", 1,
                "user", userId, Map.of("user_id", userId.toString()));

        ArgumentCaptor<OutboxEvent> eventCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(eventCaptor.capture());
        JsonNode envelope = WRITER.readTree(eventCaptor.getValue().getPayload());
        assertThat(envelope.has("organization_id")).isTrue();
        assertThat(envelope.get("organization_id").isNull()).isTrue();
        assertThat(eventCaptor.getValue().getTraceparent()).matches(
                "00-[0-9a-f]{32}-[0-9a-f]{16}-01");
        assertThat(eventCaptor.getValue().getRequestId()).matches("[A-Za-z0-9._-]{1,64}");
        assertThat(MDC.get("traceparent")).isNull();
        assertThat(MDC.get("requestId")).isNull();
    }
}

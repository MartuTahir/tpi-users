package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenAudit;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Runs the audit against the real publisher: the attempt is not a user row, so the caller names the scope. */
class AssessmentTokenAuditTest {

    private static final ObjectMapper WRITER = JsonMapper.builder().addModule(new JavaTimeModule()).build();
    private static final UUID ATTEMPT_ID = UUID.fromString("1a97fd4f-0000-4000-8000-000000000001");
    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2026-11-04T21:58:52Z");

    @Test
    void revokedWritesTheOutboxEventScopedToTheGivenOrganization() throws Exception {
        OutboxRepository outbox = mock(OutboxRepository.class);
        KafkaTopicsProperties topics = mock(KafkaTopicsProperties.class);
        when(topics.identityAuditEvents()).thenReturn("identity.audit.events");
        AssessmentTokenAudit audit = new AssessmentTokenAudit(
                new AccountEventPublisher(outbox, WRITER, mock(UserRepository.class)), topics);

        audit.revoked("practical-challenge-service", ATTEMPT_ID, ORGANIZATION_ID, NOW);

        ArgumentCaptor<OutboxEvent> saved = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(saved.capture());
        JsonNode envelope = WRITER.readTree(saved.getValue().getPayload());
        assertThat(envelope.path("organization_id").asText()).isEqualTo(ORGANIZATION_ID.toString());
        assertThat(envelope.path("event_type").asText()).isEqualTo("ASSESSMENT_TOKEN_REVOKED");
        assertThat(envelope.path("payload").path("attempt_id").asText()).isEqualTo(ATTEMPT_ID.toString());
    }
}

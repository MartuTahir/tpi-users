package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationBatchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The E1 entries ceiling: the producer contract fixes 200 per message and
 * Usuarios keeps a configurable safety boundary above it. An oversized payload
 * is poison, so a defective producer cannot open an arbitrarily large
 * transaction instead of the agreed batches.
 */
class CohortInvitationListenerTest {

    private static final int MAX_ENTRIES = 3;

    private final ObjectMapper mapper = JsonMapper.builder().addModule(new JavaTimeModule()).build();

    private InvitationBatchService batches;
    private CohortInvitationListener listener;

    @BeforeEach
    void setUp() {
        batches = mock(InvitationBatchService.class);
        InvitationContractProperties contract = new InvitationContractProperties(
                "COHORT_INVITATIONS_REQUESTED", 1, "tema-02-cursos-matricula");
        InvitationProperties properties = new InvitationProperties(5, 500, MAX_ENTRIES,
                Duration.ofDays(30), Duration.ofDays(30),
                new InvitationProperties.Rate(10, Duration.ofHours(1), 10, Duration.ofHours(1),
                        3, Duration.ofMinutes(15), 10, Duration.ofMinutes(15),
                        120, Duration.ofMinutes(15),
                        30, Duration.ofMinutes(15)));
        listener = new CohortInvitationListener(mapper, contract, batches, properties);
    }

    private static String eventWithEntries(int entries) {
        StringBuilder entriesJson = new StringBuilder();
        for (int i = 0; i < entries; i++) {
            if (entriesJson.length() > 0) {
                entriesJson.append(',');
            }
            entriesJson.append("{\"roster_entry_id\":\"").append(UUID.randomUUID())
                    .append("\",\"email\":\"entry").append(i).append("@utn.edu.ar\"}");
        }
        return """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                           "link_ttl_seconds":604800,"resend":false,"entries":[%s]}}
               """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), entriesJson);
    }

    @Test
    void the_ceiling_itself_is_accepted() {
        listener.consume(eventWithEntries(MAX_ENTRIES));

        verify(batches).handle(any(), any(), any());
    }

    @Test
    void camel_case_envelope_is_ignored_as_an_unknown_event() {
        String legacyEnvelope = """
                {"eventId":"%s","eventType":"COHORT_INVITATIONS_REQUESTED","eventVersion":1,
                 "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                 "payload":{"batchId":"%s","courseCohortId":"%s","courseName":"Programacion IV",
                            "linkTtlSeconds":604800,"resend":false,"entries":[]}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        listener.consume(legacyEnvelope);

        verify(batches, never()).handle(any(), any(), any());
    }

    @Test
    void one_entry_above_the_ceiling_is_poison() {
        assertThatThrownBy(() -> listener.consume(eventWithEntries(MAX_ENTRIES + 1)))
                .isInstanceOf(CourseEventPoisonException.class);
        verify(batches, never()).handle(any(), any(), any());
    }

    @Test
    void envelope_and_payload_organization_must_match_before_the_batch_is_applied() {
        String mismatch = """
                {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                 "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                 "organization_id":"00000000-0000-4000-8000-000000000001",
                 "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                            "organization_id":"00000000-0000-4000-8000-000000000002",
                            "link_ttl_seconds":604800,"resend":false,"entries":[]}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> listener.consume(mismatch)).isInstanceOf(CourseEventPoisonException.class);
        verify(batches, never()).handle(any(), any(), any());
    }
}

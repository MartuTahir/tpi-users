package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventEnvelopeTest {

    @Test
    void createsTheRequiredVersionedEnvelope() {
        UUID organizationId = UUID.randomUUID();
        EventEnvelope<Map<String, String>> envelope =
                EventEnvelope.create("STUDENT_REGISTERED", 1, organizationId, Map.of("userId", "user-1"));

        assertThat(envelope.eventId()).isInstanceOf(UUID.class);
        assertThat(envelope.eventType()).isEqualTo("STUDENT_REGISTERED");
        assertThat(envelope.eventVersion()).isEqualTo(1);
        assertThat(envelope.timestamp()).isBeforeOrEqualTo(Instant.now());
        assertThat(envelope.producer()).isEqualTo("tema-01-users-service");
        assertThat(envelope.organizationId()).isEqualTo(organizationId);
        assertThat(envelope.payload()).containsEntry("userId", "user-1");
    }

    @Test
    void permitsNullOrganizationForPlatformEventsWithoutChangingVersion() {
        EventEnvelope<Map<String, String>> envelope =
                EventEnvelope.create("ADMIN_BOOTSTRAP_CREATED", 1, null, Map.of("userId", "user-1"));

        assertThat(envelope.organizationId()).isNull();
        assertThat(envelope.eventVersion()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL_ACCOUNT_ACTIVATION", "STUDENT_ENROLLED", "PASSWORD_CHANGED", "A1"})
    void acceptsScreamingSnakeCaseEventTypes(String eventType) {
        assertThat(EventEnvelope.create(eventType, 1, Map.of()).eventType()).isEqualTo(eventType);
    }

    @ParameterizedTest
    @ValueSource(strings = {"student_registered", "STUDENT REGISTERED", "_STUDENT", "STUDENT_",
            "STUDENT__REGISTERED", "STUDENT-REGISTERED", ""})
    void rejectsEventTypesThatDoNotFollowThePlatformConvention(String eventType) {
        assertThatThrownBy(() -> EventEnvelope.create(eventType, 1, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SCREAMING_SNAKE_CASE");
    }

    @Test
    void acceptsLaterPositiveContractVersions() {
        assertThat(EventEnvelope.create("STUDENT_REGISTERED", 2, Map.of()).eventVersion()).isEqualTo(2);
    }

    @Test
    void rejectsNonPositiveContractVersions() {
        assertThatThrownBy(() -> EventEnvelope.create("STUDENT_REGISTERED", 0, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive integer");
    }
}

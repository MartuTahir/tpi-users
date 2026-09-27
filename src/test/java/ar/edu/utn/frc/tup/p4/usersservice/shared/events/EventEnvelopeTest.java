package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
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
        EventEnvelope<Map<String, String>> envelope =
                EventEnvelope.create("STUDENT-REGISTERED", 1, Map.of("userId", "user-1"));

        assertThat(envelope.eventId()).isInstanceOf(UUID.class);
        assertThat(envelope.eventType()).isEqualTo("STUDENT-REGISTERED");
        assertThat(envelope.eventVersion()).isEqualTo(1);
        assertThat(envelope.timestamp()).isBeforeOrEqualTo(Instant.now());
        assertThat(envelope.producer()).isEqualTo("tema-01-users");
        assertThat(envelope.payload()).containsEntry("userId", "user-1");
    }

    // Both separators are in use by contracts this service does not own:
    // tpi-notifications consumes EMAIL_* and Courses publishes STUDENT_ENROLLED.
    @ParameterizedTest
    @ValueSource(strings = {"EMAIL_ACCOUNT_ACTIVATION", "STUDENT_ENROLLED", "PASSWORD-CHANGED", "A1"})
    void acceptsUppercaseWordsSeparatedByHyphensOrUnderscores(String eventType) {
        assertThat(EventEnvelope.create(eventType, 1, Map.of()).eventType()).isEqualTo(eventType);
    }

    @ParameterizedTest
    @ValueSource(strings = {"student-registered", "STUDENT REGISTERED", "_STUDENT", "STUDENT-",
            "STUDENT--REGISTERED", "STUDENT_-REGISTERED", ""})
    void rejectsEventTypesThatDoNotFollowThePlatformConvention(String eventType) {
        assertThatThrownBy(() -> EventEnvelope.create(eventType, 1, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase words separated by hyphens or underscores");
    }

    @Test
    void rejectsNonPositiveContractVersions() {
        assertThatThrownBy(() -> EventEnvelope.create("STUDENT-REGISTERED", 0, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive integer");
    }
}

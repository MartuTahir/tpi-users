package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL_2FA", "EMAIL_ACCOUNT_ACTIVATION", "STUDENT_ENROLLED", "ROLE-CHANGED"})
    void acceptsEventTypesSeparatedByHyphensOrUnderscores(String eventType) {
        assertThat(EventEnvelope.create(eventType, 1, Map.of()).eventType()).isEqualTo(eventType);
    }

    // Every mail request goes out in this envelope: an EmailType whose event
    // type fails validation rolls back the business transaction that sent it.
    @ParameterizedTest
    @EnumSource(EmailType.class)
    void acceptsTheEventTypeOfEveryMailRequest(EmailType type) {
        assertThat(EventEnvelope.create(type.eventType(), 1, Map.of()).eventType())
                .isEqualTo(type.eventType());
    }

    @ParameterizedTest
    @ValueSource(strings = {"student-registered", "STUDENT-REGISTERED_V2", "STUDENT--REGISTERED", "_EMAIL", ""})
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

package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class EmailTypeTest {

    @org.junit.jupiter.api.Test
    void staffInvitationUsesTheAgreedNotificationsEventType() {
        assertThat(EmailType.STAFF_INVITATION.eventType()).isEqualTo("EMAIL_STAFF_INVITATION");
    }

    @ParameterizedTest
    @EnumSource(EmailType.class)
    void eachTypeHasAUniqueEventType(EmailType type) {
        long duplicates = java.util.Arrays.stream(EmailType.values())
                .filter(candidate -> candidate.eventType().equals(type.eventType()))
                .count();
        assertThat(duplicates).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(EmailType.class)
    void eachEventTypeMatchesTheNotificationsCatalogNamingConvention(EmailType type) {
        assertThat(type.eventType()).matches("EMAIL_[A-Z0-9]+(?:_[A-Z0-9]+)*");
    }
}

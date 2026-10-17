package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.staff;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventWire;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class StaffMailWireContractTest {

    @Test
    void eventUsesExistingSnakeCaseEnvelopeAndSecretOnlyInInvitationEmail() {
        AccountEventPublisher outbox = mock(AccountEventPublisher.class);
        NotificationEventWire wire = new NotificationEventWire();
        UserRepository users = mock(UserRepository.class);
        NotificationEventPublisher mails = new NotificationEventPublisher(outbox,
                new KafkaTopicsProperties("users", "notifications", "audit", "courses"), wire);
        NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
        StaffNotificationAdapter adapter = new StaffNotificationAdapter(mails,
                users, preferences);
        UUID invitationId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        String rawLink = "https://front.example/staff-invitation#token=raw-secret";
        ArgumentCaptor<EventEnvelope<?>> envelope = ArgumentCaptor.forClass(EventEnvelope.class);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);

        adapter.staffInvitationIssued(invitationId, organizationId, "invitee@utn.edu.ar", Role.GESTOR,
                "Alicia", rawLink, Instant.parse("2026-10-16T12:00:00Z"));

        verify(outbox).publishSerialized(eq("notifications"), eq(invitationId.toString()),
                envelope.capture(), eq("whitelist"), eq(invitationId), payload.capture());
        EventEnvelope<?> sent = envelope.getValue();
        assertThat(sent.eventType()).isEqualTo("EMAIL_STAFF_INVITATION");
        assertThat(sent.eventId()).isNotNull();
        String json = payload.getValue();
        assertThat(wire.serialize(sent)).isEqualTo(json);
        assertThat(json).contains("\"event_id\":\"" + sent.eventId() + "\"");
        assertThat(json).contains("\"event_id\"", "\"event_type\"", "\"event_version\"",
                "\"timestamp\"", "\"producer\"", "\"payload\"", "\"to\"", "\"variables\"");
        assertThat(json).contains("\"organization_id\":\"" + organizationId + "\"");
        assertThat(json).contains("\"enlace\":\"" + rawLink + "\"")
                .contains("\"firstNames\":\"Alicia\"")
                .contains("\"role\":\"GESTOR\"")
                .doesNotContain("\"token\"");
        verify(preferences, never()).getPreferences(any());
        verify(preferences, never()).isEnabled(any(), any());
    }
}

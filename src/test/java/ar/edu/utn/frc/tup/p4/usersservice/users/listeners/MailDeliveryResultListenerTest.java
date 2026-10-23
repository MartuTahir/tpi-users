package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.MailDeliveryContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.MailDeliveryResultPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventWire;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationDeliveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Contract gate of E5: only a well-formed {@code MAIL_DELIVERY_RESULT} of the
 * configured version and producer reaches the delivery service, and only a
 * malformed one of our own type becomes poison. Foreign types on the shared
 * topic are ignored, never dead-lettered.
 */
class MailDeliveryResultListenerTest {

    private static final UUID EVENT_ID = UUID.fromString("aaaa1111-bbbb-2222-cccc-333344445555");
    private static final UUID MAIL_EVENT_ID = UUID.fromString("bbbb1111-cccc-2222-dddd-333344445555");

    private InvitationDeliveryService deliveries;
    private MailDeliveryResultListener listener;

    @BeforeEach
    void setUp() {
        deliveries = mock(InvitationDeliveryService.class);
        listener = new MailDeliveryResultListener(new NotificationEventWire(),
                new MailDeliveryContractProperties("MAIL_DELIVERY_RESULT", 1,
                        "tema-11-social-notifications"),
                deliveries);
    }

    private static String payload(String override) {
        return """
                {"mail_event_id":"%s","correlation_id":"roster-entry","recipient":"ana@utn.edu.ar",
                 "occurred_at":"2026-10-20T12:00:00Z","status":"SENT","reason":null%s}
                """.formatted(MAIL_EVENT_ID, override);
    }

    private static String event(String type, int version, String producer, String payload) {
        return """
                {"event_id":"%s","event_type":"%s","event_version":%d,
                 "producer":"%s","timestamp":"2026-10-20T12:00:00Z","payload":%s}
                """.formatted(EVENT_ID, type, version, producer, payload);
    }

    private String valid(String payload) {
        return event("MAIL_DELIVERY_RESULT", 1, "tema-11-social-notifications", payload);
    }

    @Test
    void a_valid_result_reaches_the_delivery_service() {
        listener.consume(valid(payload("")));

        ArgumentCaptor<MailDeliveryResultPayload> result = ArgumentCaptor.forClass(
                MailDeliveryResultPayload.class);
        verify(deliveries).handle(eq(EVENT_ID), result.capture());
        assertThat(result.getValue().mailEventId()).isEqualTo(MAIL_EVENT_ID);
        assertThat(result.getValue().status()).isEqualTo("SENT");
        assertThat(result.getValue().recipient()).isEqualTo("ana@utn.edu.ar");
    }

    @Test
    void another_type_on_the_shared_topic_is_ignored() {
        listener.consume(event("EMAIL_COURSE_INVITATION_NEW", 1, "tema-02-cursos-matricula",
                payload("")));

        verifyNoInteractions(deliveries);
    }

    @Test
    void an_unsupported_version_is_ignored_without_poisoning_the_topic() {
        listener.consume(event("MAIL_DELIVERY_RESULT", 2, "tema-11-social-notifications",
                payload("")));

        verifyNoInteractions(deliveries);
    }

    @Test
    void a_record_that_is_not_json_is_ignored() {
        listener.consume("not-json");

        verifyNoInteractions(deliveries);
    }

    @Test
    void a_foreign_producer_of_our_type_is_poison() {
        assertThatThrownBy(() -> listener.consume(event("MAIL_DELIVERY_RESULT", 1, "evil",
                payload(""))))
                .isInstanceOf(MailDeliveryResultPoisonException.class);
        verifyNoInteractions(deliveries);
    }

    @Test
    void an_unpublished_status_is_poison_because_producers_never_emit_it() {
        assertThatThrownBy(() -> listener.consume(valid(payload("").replace("\"SENT\"", "\"QUEUED\""))))
                .isInstanceOf(MailDeliveryResultPoisonException.class);
        verifyNoInteractions(deliveries);
    }

    @Test
    void a_missing_mail_event_id_is_poison() {
        assertThatThrownBy(() -> listener.consume(valid(payload("").replace(
                "\"mail_event_id\":\"" + MAIL_EVENT_ID + "\",", ""))))
                .isInstanceOf(MailDeliveryResultPoisonException.class);
        verifyNoInteractions(deliveries);
    }

    @Test
    void a_missing_occurred_at_is_poison() {
        assertThatThrownBy(() -> listener.consume(valid(payload("").replace(
                "\"occurred_at\":\"2026-10-20T12:00:00Z\",", ""))))
                .isInstanceOf(MailDeliveryResultPoisonException.class);
        verifyNoInteractions(deliveries);
    }

    @Test
    void a_new_payload_field_is_tolerated() {
        listener.consume(valid(payload(",\"provider_trace\":\"trace-1\"")));

        verify(deliveries).handle(eq(EVENT_ID), any());
    }
}

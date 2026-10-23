package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationDeliveryStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenState;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.MailDeliveryResultListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E5 acceptance end to end, without a broker: a real E1 batch issues the link
 * and queues E4, and the delivery-result listener is invoked directly with the
 * id of that E4. Covers the applied result, the redelivery, a bounce after the
 * relay accepted the mail, and the joins that must discard a result (rotated,
 * revoked, other recipient). The listener IT context has no broker and the
 * shared database is never cleaned, so every assertion is scoped to its own
 * cohort or roster entry.
 */
class InvitationDeliveryResultIT extends AbstractIntegrationTest {

    private static final String E1_PRODUCER = "tema-02-cursos-matricula";

    @Autowired CohortInvitationListener invitations;
    @Autowired MailDeliveryResultListener deliveries;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ProcessedEventRepository processedEvents;
    @Autowired InvitationTokenService tokens;
    @Autowired ObjectMapper mapper;

    /** One issued invitation: the link, and the E4 the delivery result answers. */
    private record Issued(UUID mailEventId, UUID cohort, UUID entry, String email, String token) { }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private void activeStudent(String email) {
        User user = User.create("Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(user);
    }

    private String requested(UUID cohort, boolean resend, UUID entry, String email) {
        return """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"%s",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                           "link_ttl_seconds":604800,"resend":%s,"entries":[
                           {"roster_entry_id":"%s","email":"%s"}]}}
               """.formatted(UUID.randomUUID(), E1_PRODUCER, UUID.randomUUID(), cohort, resend,
                entry, email);
    }

    private String result(UUID eventId, UUID mailEventId, String recipient, String status,
                          Instant occurredAt) {
        return """
               {"event_id":"%s","event_type":"MAIL_DELIVERY_RESULT","event_version":1,
                "producer":"tema-11-social-notifications","timestamp":"%s",
                "payload":{"mail_event_id":"%s","correlation_id":"roster-entry",
                           "recipient":"%s","occurred_at":"%s","status":"%s","reason":null}}
               """.formatted(eventId, occurredAt, mailEventId, recipient, occurredAt, status);
    }

    private List<OutboxEvent> queuedMails(UUID entry) {
        return outbox.findAll().stream()
                .filter(e -> e.getEventType().equals(EmailType.COURSE_INVITATION_EXISTING.eventType())
                        || e.getEventType().equals(EmailType.COURSE_INVITATION_NEW.eventType()))
                .filter(e -> entry.equals(e.getAggregateId()))
                .sorted(Comparator.comparing(OutboxEvent::getCreatedAt))
                .toList();
    }

    private String linkToken(OutboxEvent mail) {
        try {
            JsonNode payload = mapper.readTree(mail.getPayload()).path("payload");
            String link = payload.path("variables").path("enlace").asText();
            return link.substring(link.indexOf("token=") + "token=".length());
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Issued issue(String prefix) {
        String email = uniqueEmail(prefix);
        activeStudent(email);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        invitations.consume(requested(cohort, false, entry, email));
        OutboxEvent mail = queuedMails(entry).get(0);
        return new Issued(mail.getEventId(), cohort, entry, email, linkToken(mail));
    }

    private InvitationTokenState state(String token) {
        return tokens.peek(token).orElseThrow();
    }

    @Test
    void sent_is_applied_and_the_link_stays_redeemable() {
        Issued issued = issue("sent");
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID eventId = UUID.randomUUID();

        deliveries.consume(result(eventId, issued.mailEventId(), issued.email(), "SENT", occurredAt));

        InvitationTokenState applied = state(issued.token());
        assertThat(applied.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
        assertThat(applied.deliveryUpdatedAt()).isEqualTo(occurredAt);
        assertThat(applied.version()).isEqualTo(2);
        assertThat(processedEvents.existsById(eventId.toString())).isTrue();
    }

    @Test
    void a_redelivered_result_leaves_the_state_untouched() {
        Issued issued = issue("dupe");
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID eventId = UUID.randomUUID();
        String event = result(eventId, issued.mailEventId(), issued.email(), "SENT", occurredAt);

        deliveries.consume(event);
        InvitationTokenState first = state(issued.token());
        deliveries.consume(event);

        assertThat(state(issued.token())).isEqualTo(first);
        assertThat(processedEvents.existsById(eventId.toString())).isTrue();
    }

    @Test
    void a_bounce_after_the_relay_accepted_the_mail_still_applies_and_never_rewinds() {
        Issued issued = issue("bounce");
        Instant sentAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(2, ChronoUnit.MINUTES);

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", sentAt));
        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "BOUNCED", sentAt.plus(1, ChronoUnit.MINUTES)));
        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", sentAt.plus(2, ChronoUnit.MINUTES)));

        assertThat(state(issued.token()).deliveryStatus())
                .isEqualTo(InvitationDeliveryStatus.BOUNCED);
    }

    @Test
    void a_result_for_a_rotated_link_is_discarded_and_the_new_link_stays_queued() {
        Issued issued = issue("rotated");

        invitations.consume(requested(issued.cohort(), true, issued.entry(), issued.email()));
        OutboxEvent newMail = queuedMails(issued.entry()).get(1);
        String newToken = linkToken(newMail);

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", Instant.now()));

        assertThat(tokens.peek(issued.token())).isEmpty();
        assertThat(state(newToken).deliveryStatus()).isEqualTo(InvitationDeliveryStatus.QUEUED);
        assertThat(state(newToken).deliveryUpdatedAt()).isNull();
    }

    @Test
    void a_result_for_a_revoked_link_is_discarded() {
        Issued issued = issue("revoked");

        assertThat(tokens.revokeCohort(issued.cohort())).isEqualTo(1);
        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "FAILED", Instant.now()));

        assertThat(tokens.peek(issued.token())).isEmpty();
    }

    @Test
    void a_result_addressed_to_another_recipient_is_ignored() {
        Issued issued = issue("recipient");

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(),
                uniqueEmail("intruder"), "BOUNCED", Instant.now()));

        InvitationTokenState unchanged = state(issued.token());
        assertThat(unchanged.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.QUEUED);
        assertThat(unchanged.deliveryReason()).isNull();
    }
}

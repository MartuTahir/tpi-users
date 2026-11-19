package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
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
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

/**
 * E5 acceptance end to end, without a broker: a real E1 batch issues the link
 * and queues E4, and the delivery-result listener is invoked directly with the
 * id of that E4. Covers the applied result, the redelivery, a bounce after the
 * relay accepted the mail, the joins that must discard a result (rotated,
 * revoked, other recipient), and the three races in which the link is consumed,
 * revoked or rotated between the read and the compare-and-set: none of them may
 * bring a single-use link back. The listener IT context has no broker and the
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
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean EphemeralTokenService ephemeral;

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
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV","organization_id":"00000000-0000-4000-8000-000000000001",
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

    private String mailKey(UUID mailEventId) {
        return "invit:mail:" + mailEventId;
    }

    /** Key of the token the mail index points at. */
    private String tokenKey(Issued issued) {
        String hash = ephemeral.find(mailKey(issued.mailEventId())).orElseThrow();
        return "invit:token:" + hash;
    }

    /**
     * Arms one interleaving: the listener reads the token, then {@code winner}
     * runs (redeem, revoke, rotation) before the compare-and-set. Only the
     * first read is armed, so a retry sees the real, already-changed key.
     */
    private void letTheWinnerRunAfterTheRead(String tokenKey, Runnable winner) {
        AtomicBoolean armed = new AtomicBoolean(true);
        doAnswer(invocation -> {
            Object value = invocation.callRealMethod();
            if (armed.compareAndSet(true, false)) {
                winner.run();
            }
            return value;
        }).when(ephemeral).find(tokenKey);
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
        assertThat(applied.version()).isEqualTo(InvitationTokenState.CURRENT_VERSION);
        assertThat(applied.mailEventId()).isEqualTo(issued.mailEventId());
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
    void a_bounce_reported_with_a_clock_behind_the_previous_one_still_applies() {
        Issued issued = issue("skew");
        Instant sentAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", sentAt));
        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "BOUNCED", sentAt.minus(30, ChronoUnit.SECONDS)));

        InvitationTokenState applied = state(issued.token());
        assertThat(applied.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.BOUNCED);
        // The stamp never moves back, so a later result is never "older" than a
        // real bounce just because the relay's clock drifted.
        assertThat(applied.deliveryUpdatedAt()).isEqualTo(sentAt);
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
        assertThat(ephemeral.find(mailKey(issued.mailEventId()))).isEmpty();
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

    @Test
    void redeeming_the_link_drops_the_mail_index_instead_of_leaving_it_until_its_ttl() {
        Issued issued = issue("redeem-index");

        assertThat(tokens.consume(issued.token())).isPresent();

        assertThat(ephemeral.find(mailKey(issued.mailEventId()))).isEmpty();
    }

    @Test
    void a_consume_that_wins_the_race_between_read_and_write_is_never_resurrected() {
        Issued issued = issue("race-consume");
        String tokenKey = tokenKey(issued);
        letTheWinnerRunAfterTheRead(tokenKey, () -> ephemeral.consume(tokenKey));

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", Instant.now()));

        assertThat(ephemeral.find(tokenKey)).isEmpty();
        assertThat(tokens.peek(issued.token())).isEmpty();
        assertThat(ephemeral.find(mailKey(issued.mailEventId()))).isEmpty();
    }

    @Test
    void a_revocation_that_wins_the_race_is_never_undone_by_a_result() {
        Issued issued = issue("race-revoke");
        String tokenKey = tokenKey(issued);
        letTheWinnerRunAfterTheRead(tokenKey, () -> tokens.revokeCohort(issued.cohort()));

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "BOUNCED", Instant.now()));

        assertThat(ephemeral.find(tokenKey)).isEmpty();
        assertThat(tokens.peek(issued.token())).isEmpty();
        assertThat(ephemeral.find(mailKey(issued.mailEventId()))).isEmpty();
    }

    @Test
    void a_rotation_that_wins_the_race_leaves_the_new_link_queued() {
        Issued issued = issue("race-resend");
        String oldKey = tokenKey(issued);
        letTheWinnerRunAfterTheRead(oldKey, () -> invitations.consume(
                requested(issued.cohort(), true, issued.entry(), issued.email())));

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", Instant.now()));

        OutboxEvent newMail = queuedMails(issued.entry()).get(1);
        assertThat(ephemeral.find(oldKey)).isEmpty();
        assertThat(tokens.peek(issued.token())).isEmpty();
        assertThat(state(linkToken(newMail)).deliveryStatus())
                .isEqualTo(InvitationDeliveryStatus.QUEUED);
    }

    @Test
    void a_state_with_fields_this_release_does_not_know_still_applies_the_result() {
        Issued issued = issue("additive");
        String key = tokenKey(issued);
        String stored = ephemeral.find(key).orElseThrow();
        redis.opsForValue().set(key, stored.replace("}", ",\"futureField\":true}"));

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", Instant.now()));

        assertThat(state(issued.token()).deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
    }

    @Test
    void a_state_written_before_the_delivery_fields_existed_is_read_as_queued() throws Exception {
        Issued issued = issue("legacy");
        String key = tokenKey(issued);
        ObjectNode legacy = (ObjectNode) mapper.readTree(ephemeral.find(key).orElseThrow());
        legacy.remove("deliveryStatus");
        legacy.remove("deliveryUpdatedAt");
        legacy.remove("deliveryReason");
        legacy.remove("mailEventId");
        redis.opsForValue().set(key, mapper.writeValueAsString(legacy));

        deliveries.consume(result(UUID.randomUUID(), issued.mailEventId(), issued.email(),
                "SENT", Instant.now()));

        assertThat(state(issued.token()).deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
    }

    @Test
    void the_compare_and_set_never_recreates_a_deleted_key() {
        String key = "test:cas:" + UUID.randomUUID();
        ephemeral.save(key, "read-value", Duration.ofMinutes(5));

        assertThat(ephemeral.replaceIfUnchanged(key, "stale-value", "new")).isFalse();
        assertThat(ephemeral.find(key)).contains("read-value");

        assertThat(ephemeral.replaceIfUnchanged(key, "read-value", "new")).isTrue();
        assertThat(ephemeral.find(key)).contains("new");

        ephemeral.delete(key);
        assertThat(ephemeral.replaceIfUnchanged(key, "new", "zombie")).isFalse();
        assertThat(ephemeral.find(key)).isEmpty();
    }

    @Test
    void the_compare_and_set_keeps_the_ttl_the_key_already_had() {
        String key = "test:cas-ttl:" + UUID.randomUUID();
        ephemeral.save(key, "v1", Duration.ofMinutes(10));
        Long before = redis.getExpire(key);

        assertThat(ephemeral.replaceIfUnchanged(key, "v1", "v2")).isTrue();
        Long after = redis.getExpire(key);

        assertThat(after).isNotNull().isPositive().isLessThanOrEqualTo(before);
        assertThat(redis.getExpire(key)).isGreaterThan(Duration.ofMinutes(8).toSeconds());
        ephemeral.delete(key);
    }
}

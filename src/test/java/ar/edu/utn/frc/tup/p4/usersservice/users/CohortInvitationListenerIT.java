package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventWire;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * P-A acceptance: one E1 batch produces one E2 with every entry classified,
 * one E4 per invited address and the token-issued audit trail; a repeated
 * eventId changes nothing; {@code resend:false} keeps a live link while
 * {@code resend:true} rotates it. The listener is invoked directly, as in
 * {@code CourseValidationListenerIT}: the IT context has no broker and the
 * shared database is never cleaned, so every assertion is scoped to this
 * test's own cohort or roster entry.
 */
class CohortInvitationListenerIT extends AbstractIntegrationTest {

    private static final String PRODUCER = "tema-02-cursos-matricula";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired CohortInvitationListener listener;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ProcessedEventRepository processedEvents;
    @Autowired InvitationTokenService tokens;
    @Autowired ObjectMapper mapper;
    /** Spy that lets one test break the mail serialization mid-transaction. */
    @MockitoSpyBean NotificationEventWire mailWire;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private User account(String email, Role role, AccountStatus status) {
        User u = User.createForOrganization(TUP_ID, "Ana", "Perez", email, "$2a$12$h", role, "v1");
        u.forceStatusForTest(status);
        return repo.saveAndFlush(u);
    }

    /**
     * Builds an E1 envelope. {@code entries} alternates rosterEntryId and email.
     */
    private String envelopeWith(UUID eventId, UUID cohortId, boolean resend, String... entries) {
        StringBuilder json = new StringBuilder();
        for (int i = 0; i < entries.length; i += 2) {
            if (json.length() > 0) {
                json.append(',');
            }
            json.append("{\"roster_entry_id\":\"").append(entries[i])
                    .append("\",\"email\":\"").append(entries[i + 1]).append("\"}");
        }
        return """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"%s",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                           "organization_id":"%s",
                           "link_ttl_seconds":604800,"resend":%s,"entries":[%s]}}
               """.formatted(eventId, PRODUCER, UUID.randomUUID(), cohortId, TUP_ID, resend, json);
    }

    @Test
    void an_event_without_organization_is_rejected_and_writes_nothing() {
        UUID cohort = UUID.randomUUID();
        String event = envelopeWith(UUID.randomUUID(), cohort, false,
                UUID.randomUUID().toString(), uniqueEmail("no-org"))
                .replace("\"organization_id\":\"" + TUP_ID + "\",", "");

        assertThatThrownBy(() -> listener.consume(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no organization_id");

        assertThat(classificationsFor(cohort)).isEmpty();
    }

    private List<JsonNode> classificationsFor(UUID cohortId) {
        return outbox.findAll().stream()
                .filter(e -> "COHORT_INVITATIONS_CLASSIFIED".equals(e.getEventType()))
                .filter(e -> cohortId.equals(e.getAggregateId()))
                .map(this::payload)
                .toList();
    }

    private List<JsonNode> mailsFor(UUID rosterEntryId, EmailType type) {
        return outbox.findAll().stream()
                .filter(e -> type.eventType().equals(e.getEventType()))
                .filter(e -> rosterEntryId.equals(e.getAggregateId()))
                .map(this::payload)
                .toList();
    }

    private JsonNode payload(OutboxEvent event) {
        try {
            return mapper.readTree(event.getPayload()).get("payload");
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private JsonNode classificationFor(UUID cohortId, UUID rosterEntryId) {
        return classificationsFor(cohortId).stream()
                .flatMap(p -> p.path("entries").valueStream())
                .filter(entry -> rosterEntryId.toString().equals(entry.path("roster_entry_id").asText()))
                .findFirst()
                .orElseThrow();
    }

    private String linkToken(JsonNode mail) {
        String link = mail.path("variables").path("enlace").asText();
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    private String linkTokenFrom(Map<String, Object> variables) {
        String link = (String) variables.get("enlace");
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    private long tokenIssuedAuditsFor(UUID cohortId) {
        return outbox.findAll().stream()
                .filter(e -> "INVITATION_TOKEN_ISSUED".equals(e.getEventType()))
                .filter(e -> cohortId.toString().equals(payload(e).path("course_cohort_id").asText()))
                .count();
    }

    @Test
    void one_batch_produces_one_E2_two_E4_and_no_mail_for_the_skipped_entry() {
        String existingEmail = uniqueEmail("existing");
        account(existingEmail, Role.STUDENT, AccountStatus.ACTIVE);
        String newEmail = uniqueEmail("new");
        String adminEmail = uniqueEmail("admin");
        account(adminEmail, Role.ADMIN, AccountStatus.ACTIVE);

        UUID cohort = UUID.randomUUID();
        UUID existingEntry = UUID.randomUUID();
        UUID newEntry = UUID.randomUUID();
        UUID adminEntry = UUID.randomUUID();
        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false,
                existingEntry.toString(), existingEmail,
                newEntry.toString(), newEmail,
                adminEntry.toString(), adminEmail));

        assertThat(classificationsFor(cohort)).hasSize(1);
        assertThat(classificationFor(cohort, existingEntry).path("kind").asText()).isEqualTo("EXISTING");
        assertThat(classificationFor(cohort, existingEntry).path("expires_at").isNull()).isFalse();
        assertThat(classificationFor(cohort, newEntry).path("kind").asText()).isEqualTo("NEW");
        assertThat(classificationFor(cohort, adminEntry).path("kind").asText()).isEqualTo("SKIPPED");
        assertThat(classificationFor(cohort, adminEntry).path("reason").asText()).isEqualTo("NOT_A_STUDENT");
        assertThat(classificationFor(cohort, adminEntry).path("expires_at").isNull()).isTrue();

        List<JsonNode> existingMails = mailsFor(existingEntry, EmailType.COURSE_INVITATION_EXISTING);
        List<JsonNode> newMails = mailsFor(newEntry, EmailType.COURSE_INVITATION_NEW);
        assertThat(existingMails).hasSize(1);
        assertThat(newMails).hasSize(1);
        assertThat(mailsFor(adminEntry, EmailType.COURSE_INVITATION_NEW)).isEmpty();
        assertThat(existingMails.get(0).path("to").asText()).isEqualTo(existingEmail);
        assertThat(existingMails.get(0).path("correlation_id").asText()).isEqualTo(existingEntry.toString());
        assertThat(existingMails.get(0).path("variables").path("materia").asText())
                .isEqualTo("Programacion IV");
        assertThat(existingMails.get(0).path("variables").path("enlace").asText())
                .startsWith("https://app.tpi.utn.frc/o/tup/invitation#token=");
        assertThat(newMails.get(0).path("to").asText()).isEqualTo(newEmail);
        assertThat(tokenIssuedAuditsFor(cohort)).isEqualTo(2);
    }

    @Test
    void Kafka_trace_headers_are_restored_for_all_derived_outbox_events() {
        String email = uniqueEmail("trace");
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String requestId = "invitation-event-42";
        ConsumerRecord<String, String> record = new ConsumerRecord<>("courses.events", 0, 0,
                cohort.toString(), envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));
        record.headers().add(new RecordHeader("traceparent", traceparent.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("X-Request-Id", requestId.getBytes(StandardCharsets.UTF_8)));

        listener.consumeRecord(record);

        List<OutboxEvent> derived = outbox.findAll().stream()
                .filter(event -> cohort.equals(event.getAggregateId()) || entry.equals(event.getAggregateId()))
                .toList();
        assertThat(derived).isNotEmpty().allSatisfy(event -> {
            assertThat(event.getTraceparent()).isEqualTo(traceparent);
            assertThat(event.getRequestId()).isEqualTo(requestId);
        });
        assertThat(MDC.get("traceparent")).isNull();
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void a_redelivered_eventId_changes_nothing() {
        String email = uniqueEmail("dupe");
        account(email, Role.STUDENT, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String event = envelopeWith(eventId, cohort, false, UUID.randomUUID().toString(), email);

        listener.consume(event);
        listener.consume(event);

        assertThat(classificationsFor(cohort)).hasSize(1);
        assertThat(processedEvents.existsById(eventId.toString())).isTrue();
    }

    @Test
    void resend_false_keeps_the_live_link_and_only_republishes_E2() {
        String email = uniqueEmail("keep");
        account(email, Role.STUDENT, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));
        String token = linkToken(mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING).get(0));

        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));

        assertThat(mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING)).hasSize(1);
        assertThat(classificationsFor(cohort)).hasSize(2);
        assertThat(tokens.peek(token)).isPresent();
    }

    @Test
    void resend_true_rotates_the_link_without_resetting_the_attempt_budget() {
        String email = uniqueEmail("rotate");
        account(email, Role.STUDENT, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));
        String oldToken = linkToken(mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING).get(0));
        for (int attempt = 0; attempt < 5; attempt++) {
            tokens.recordCodeAttempt(cohort, email);
        }

        listener.consume(envelopeWith(UUID.randomUUID(), cohort, true, entry.toString(), email));

        List<JsonNode> mails = mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING);
        assertThat(mails).hasSize(2);
        java.util.Set<String> tokensInMails = mails.stream().map(this::linkToken)
                .collect(java.util.stream.Collectors.toSet());
        assertThat(tokensInMails).contains(oldToken).hasSize(2);
        String newToken = tokensInMails.stream().filter(t -> !t.equals(oldToken)).findFirst().orElseThrow();
        assertThat(tokens.peek(oldToken)).isEmpty();
        assertThat(tokens.peek(newToken)).isPresent();
        // Contract rule 2: the budget belongs to the (cohort, e-mail) pair and
        // survives the resend; only a successful redeem or expiry clears it.
        assertThat(tokens.codeAttempts(cohort, email)).isEqualTo(5);
    }

    @Test
    void a_failed_transaction_compensates_the_token_and_the_redelivery_emits_the_mail() throws Exception {
        String email = uniqueEmail("rollback");
        account(email, Role.STUDENT, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String event = envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email);
        List<NotificationEventPublisher.MailRequestedPayload> failedMails = new ArrayList<>();

        // Serializing the E4 fails after the token was issued: MySQL and the
        // outbox roll back, and Redis must not keep a link without its mail.
        doAnswer(invocation -> {
            EventEnvelope<?> envelope = invocation.getArgument(0);
            if (envelope.payload() instanceof NotificationEventPublisher.MailRequestedPayload mail
                    && failedMails.isEmpty()) {
                failedMails.add(mail);
                throw new IllegalStateException("mail outbox down");
            }
            return invocation.callRealMethod();
        }).when(mailWire).serialize(any());

        assertThatThrownBy(() -> listener.consume(event)).isInstanceOf(IllegalStateException.class);

        assertThat(failedMails).hasSize(1);
        String rolledBackToken = linkTokenFrom(failedMails.get(0).variables());
        assertThat(tokens.peek(rolledBackToken)).isEmpty();

        // The same E1 is redelivered: its claim rolled back with the
        // transaction, so it issues a fresh link and queues E4 again.
        listener.consume(event);

        List<JsonNode> mailsAfter = mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING);
        assertThat(mailsAfter).hasSize(1);
        String redeliveredToken = linkToken(mailsAfter.get(0));
        assertThat(redeliveredToken).isNotEqualTo(rolledBackToken);
        assertThat(tokens.peek(redeliveredToken)).isPresent();
    }

    @Test
    void a_deactivated_account_is_skipped_rather_than_recreated() {
        String email = uniqueEmail("gone");
        User u = account(email, Role.STUDENT, AccountStatus.ACTIVE);
        u.deactivate();
        repo.saveAndFlush(u);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();

        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));

        JsonNode classification = classificationFor(cohort, entry);
        assertThat(classification.path("kind").asText()).isEqualTo("SKIPPED");
        assertThat(classification.path("reason").asText()).isEqualTo("DEACTIVATED");
        assertThat(mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING)).isEmpty();
    }

    @Test
    void an_old_producer_is_poison_and_is_not_retried() {
        String event = envelopeWith(UUID.randomUUID(), UUID.randomUUID(), false,
                UUID.randomUUID().toString(), uniqueEmail("poison")).replace(PRODUCER, "tema-01-users");

        assertThatThrownBy(() -> listener.consume(event)).isInstanceOf(CourseEventPoisonException.class);
    }

    @Test
    void an_unknown_type_and_an_unknown_version_are_ignored() {
        UUID typeCohort = UUID.randomUUID();
        UUID versionCohort = UUID.randomUUID();
        String unknownType = envelopeWith(UUID.randomUUID(), typeCohort, false,
                UUID.randomUUID().toString(), uniqueEmail("unknown"))
                .replace("COHORT_INVITATIONS_REQUESTED", "OTHER_EVENT");
        String unknownVersion = envelopeWith(UUID.randomUUID(), versionCohort, false,
                UUID.randomUUID().toString(), uniqueEmail("version"))
                .replace("\"event_version\":1", "\"event_version\":2");

        listener.consume(unknownType);
        listener.consume(unknownVersion);

        assertThat(classificationsFor(typeCohort)).isEmpty();
        assertThat(classificationsFor(versionCohort)).isEmpty();
    }

    @Test
    void a_malformed_payload_is_poison() {
        String event = envelopeWith(UUID.randomUUID(), UUID.randomUUID(), false,
                UUID.randomUUID().toString(), uniqueEmail("bad"))
                .replace("\"entries\":[", "\"entries\":null,\"x\":[");

        assertThatThrownBy(() -> listener.consume(event)).isInstanceOf(CourseEventPoisonException.class);
    }

    @Test
    void the_audit_payload_never_carries_the_token() {
        String email = uniqueEmail("audit");
        account(email, Role.STUDENT, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();

        listener.consume(envelopeWith(UUID.randomUUID(), cohort, false, entry.toString(), email));

        String token = linkToken(mailsFor(entry, EmailType.COURSE_INVITATION_EXISTING).get(0));
        assertThat(outbox.findAll())
                .filteredOn(e -> "INVITATION_TOKEN_ISSUED".equals(e.getEventType()))
                .filteredOn(e -> cohort.toString().equals(payload(e).path("course_cohort_id").asText()))
                .allSatisfy(e -> assertThat(e.getPayload()).doesNotContain(token));
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseValidationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CourseValidationListenerIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_ORG_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Autowired CourseValidationListener listener;
    @Autowired UserRepository repo;
    @Autowired ProcessedEventRepository processedEvents;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;

    /** A cohort id as Courses sends it: a UUID string. */
    private static final String COHORT_ID = "0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60";

    private User pendingCourse(String email) {
        User u = User.createForOrganization(TUP_ID, "Ana", "P", email, "$2a$12$h", Role.STUDENT, "v1");
        u.activate();                     // -> PENDING_COURSE
        return repo.saveAndFlush(u);
    }

    private String envelope(String eventId, UUID userId, String result) {
        return envelope(eventId, userId, result, TUP_ID);
    }

    private String envelope(String eventId, UUID userId, String result, UUID organizationId) {
        return """
               {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
                "timestamp":"2026-09-07T12:00:00Z","producer":"tema-02-cursos-matricula",
                "organization_id":%s,
                "payload":{"enrollment_id":"%s","course_cohort_id":"%s","student_id":"%s",
                           "validation_type":"%s","enrolled_at":"2026-09-07T11:59:00Z"}}
               """.formatted(eventId, organizationId == null ? "null" : "\"" + organizationId + "\"",
                UUID.randomUUID(), COHORT_ID, userId, result);
    }

    @Test
    void the_event_moves_the_account_to_ACTIVE() {
        User u = pendingCourse("cv1@utn.edu.ar");
        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    /**
     * The eventType/aggregateId are native OutboxEvent columns, not JSON: no
     * need to parse the payload for those two, only to reach {@code to}
     * (RegistrationIT's outboxHasStudentRegistered does the same for its own
     * event; here the recipient is the extra thing worth checking).
     */
    private boolean outboxHasEnablingResolvedFor(User u) {
        return outbox.findAll().stream().anyMatch(e -> {
            if (!EmailType.WHITELISTING_RESOLVED.eventType().equals(e.getEventType())
                    || !u.getId().equals(e.getAggregateId())) {
                return false;
            }
            try {
                return u.getEmail().equals(
                        mapper.readTree(e.getPayload()).path("payload").path("to").asText());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    @Test
    void the_event_still_activates_an_account_the_reconciler_gave_up_on() {
        // #9814: giving up only stops the roster re-checks; STUDENT_ENROLLED still wins.
        User u = pendingCourse("cv-given-up-" + UUID.randomUUID() + "@utn.edu.ar");
        u.giveUpReconcile(Instant.parse("2026-10-20T12:00:00Z"));
        u = repo.saveAndFlush(u);

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void an_enabling_result_publishes_the_ENABLING_RESOLVED_notification_to_the_outbox() {
        // Full path DoD: event in -> account ACTIVE -> outbox publication out.
        User u = pendingCourse("cv9@utn.edu.ar");

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));

        assertThat(outboxHasEnablingResolvedFor(u))
                .as("the whitelisting-resolved mail must exist for this account after activation")
                .isTrue();
    }

    @Test
    void a_NON_enabling_result_does_NOT_publish_to_the_outbox() {
        User u = pendingCourse("cv10@utn.edu.ar");

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "UNRECOGNISED_TYPE"));

        assertThat(outboxHasEnablingResolvedFor(u)).isFalse();
    }

    @Test
    void a_NON_enabling_result_does_NOT_activate_the_account() {
        User u = pendingCourse("cv8@utn.edu.ar");
        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "UNRECOGNISED_TYPE"));

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void reprocessing_the_SAME_eventId_is_a_verifiable_no_op() {
        // DEC-13, DoD criterion #6.
        User u = pendingCourse("cv2@utn.edu.ar");
        String id = UUID.randomUUID().toString();

        listener.consume(envelope(id, u.getId(), "ROSTER_MATCH"));
        long processedBefore = processedEvents.count();
        listener.consume(envelope(id, u.getId(), "ROSTER_MATCH"));   // again

        assertThat(processedEvents.count()).isEqualTo(processedBefore);
        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void an_event_for_a_missing_user_is_not_marked_as_processed() {
        String id = UUID.randomUUID().toString();
        long processedBefore = processedEvents.count();

        assertThatThrownBy(() -> listener.consume(
                envelope(id, UUID.randomUUID(), "ROSTER_MATCH")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(processedEvents.count()).isEqualTo(processedBefore);
        assertThat(processedEvents.existsById(id)).isFalse();
    }

    @Test
    void missing_or_cross_organization_context_has_no_effect_and_does_not_claim_the_event() {
        User user = pendingCourse("cv-cross-org@utn.edu.ar");
        String eventId = UUID.randomUUID().toString();
        long outboxBefore = outbox.count();
        long processedBefore = processedEvents.count();

        assertThatThrownBy(() -> listener.consume(envelope(eventId, user.getId(), "ROSTER_MATCH", OTHER_ORG_ID)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> listener.consume(envelope(eventId, user.getId(), "ROSTER_MATCH", null)))
                .isInstanceOf(RuntimeException.class);

        assertThat(repo.findById(user.getId())).get().extracting(User::getAccountStatus)
                .isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(processedEvents.existsById(eventId)).isFalse();
        assertThat(processedEvents.count()).isEqualTo(processedBefore);
        assertThat(outbox.count()).isEqualTo(outboxBefore);

        listener.consume(envelope(eventId, user.getId(), "ROSTER_MATCH", TUP_ID));
        assertThat(repo.findById(user.getId())).get().extracting(User::getAccountStatus)
                .isEqualTo(AccountStatus.ACTIVE);
        assertThat(processedEvents.existsById(eventId)).isTrue();
    }

    @Test
    void an_event_for_an_ALREADY_ACTIVE_account_does_not_fail() {
        User u = pendingCourse("cv3@utn.edu.ar");
        u.activateAfterCourseValidation();
        repo.saveAndFlush(u);

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "INVITATION_CODE"));

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void a_MANUAL_TEACHER_enrollment_also_activates_the_account() {
        // Courses publishes STUDENT_ENROLLED only for a VALIDATED enrollment,
        // whatever the path that validated it.
        User u = pendingCourse("cv13@utn.edu.ar");

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "MANUAL_TEACHER"));

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void a_MANUAL_TEACHER_approval_activates_once_and_a_redelivery_with_a_NEW_eventId_changes_nothing() {
        // Full async path: the student waited in PENDING_COURSE, the professor
        // approved, Courses published STUDENT_ENROLLED(MANUAL_TEACHER) and later
        // republished it with a fresh eventId.
        User u = pendingCourse("cv15@utn.edu.ar");
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "MANUAL_TEACHER"));
        User activated = repo.findById(u.getId()).orElseThrow();
        assertThat(activated.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(enablingResolvedCountFor(u)).isEqualTo(1);
        long outboxAfterFirst = outbox.count();

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "MANUAL_TEACHER"));

        assertThat(repo.findById(u.getId()).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(enablingResolvedCountFor(u)).isEqualTo(1);
        assertThat(outbox.count()).isEqualTo(outboxAfterFirst);
    }

    @Test
    void an_epoch_numeric_timestamp_from_Courses_is_accepted() {
        // Courses serializes with spring-kafka's JsonSerializer, whose mapper
        // may write an Instant as epoch seconds instead of ISO-8601.
        User u = pendingCourse("cv14@utn.edu.ar");
        String numericTimestamp = """
              {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
               "timestamp":1790000000.123456789,"producer":"tema-02-cursos-matricula",
               "organization_id":"%s",
               "payload":{"student_id":"%s","validation_type":"ROSTER_MATCH","course_cohort_id":"%s",
                          "enrolled_at":1790000000.0}}
              """.formatted(UUID.randomUUID(), TUP_ID, u.getId(), COHORT_ID);

        listener.consume(numericTimestamp);

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void an_event_for_an_ALREADY_ACTIVE_account_does_NOT_resend_the_enabling_mail() {
        User u = pendingCourse("cv11@utn.edu.ar");
        u.activateAfterCourseValidation();
        repo.saveAndFlush(u);

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));

        assertThat(outboxHasEnablingResolvedFor(u)).isFalse();
    }

    @Test
    void a_republished_event_with_a_NEW_eventId_sends_the_enabling_mail_only_once() {
        // Courses republishes on redelivery to recover lost events: every copy
        // carries a fresh eventId, so processed_events cannot dedupe them. The
        // account state is what keeps the mail from going out twice.
        User u = pendingCourse("cv12@utn.edu.ar");

        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));
        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "ROSTER_MATCH"));

        assertThat(enablingResolvedCountFor(u)).isEqualTo(1);
    }

    @Test
    void Kafka_trace_headers_reach_the_outbox_and_are_cleared_after_consumption() {
        User user = pendingCourse("cv-trace@utn.edu.ar");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String requestId = "course-event-42";
        ConsumerRecord<String, String> record = new ConsumerRecord<>("courses.events", 0, 0,
                user.getId().toString(), envelope(UUID.randomUUID().toString(), user.getId(), "ROSTER_MATCH"));
        record.headers().add(new RecordHeader("traceparent", traceparent.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("X-Request-Id", requestId.getBytes(StandardCharsets.UTF_8)));

        listener.consumeRecord(record);

        var mailEvent = outbox.findAll().stream()
                .filter(event -> EmailType.WHITELISTING_RESOLVED.eventType().equals(event.getEventType()))
                .filter(event -> user.getId().equals(event.getAggregateId()))
                .findFirst().orElseThrow();
        assertThat(mailEvent.getTraceparent()).isEqualTo(traceparent);
        assertThat(mailEvent.getRequestId()).isEqualTo(requestId);
        assertThat(MDC.get("traceparent")).isNull();
        assertThat(MDC.get("requestId")).isNull();
    }

    private long enablingResolvedCountFor(User u) {
        return outbox.findAll().stream()
                .filter(e -> EmailType.WHITELISTING_RESOLVED.eventType().equals(e.getEventType())
                        && u.getId().equals(e.getAggregateId()))
                .count();
    }

    @Test
    void unknown_payload_fields_do_NOT_break_processing() {
        // DEC-34: if Courses sends three extra fields, we do not break.
        User u = pendingCourse("cv4@utn.edu.ar");
        String withExtraFields = """
              {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
               "timestamp":"2026-09-07T12:00:00Z","producer":"tema-02-cursos-matricula",
               "organization_id":"%s",
               "campo_nuevo_de_cursos":"loquesea",
               "payload":{"student_id":"%s","validation_type":"ROSTER_MATCH","course_cohort_id":"c-1",
                          "otro_campo_nuevo":42}}
              """.formatted(UUID.randomUUID(), TUP_ID, u.getId());

        listener.consume(withExtraFields);

        assertThat(repo.findById(u.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void result_and_courseId_are_NOT_persisted() {
        // DEC-09: Courses owns that data. Duplicating it here would be a second
        // source of truth, which is exactly what the v5 revision fixed.
        User u = pendingCourse("cv5@utn.edu.ar");
        listener.consume(envelope(UUID.randomUUID().toString(), u.getId(), "INVITATION_CODE"));

        assertThat(repo.findById(u.getId()).orElseThrow().toString())
                .doesNotContain("INVITATION_CODE").doesNotContain(COHORT_ID);
    }

    @Test
    void anUnknownEventTypeIsIgnoredSafely() {
        User user = pendingCourse("cv6@utn.edu.ar");
        long processedBefore = processedEvents.count();
        String unknownEvent = """
                {"event_id":"%s","event_type":"COURSE_ARCHIVED","event_version":1,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"tema-02-cursos-matricula",
                 "payload":{"student_id":"%s","validation_type":"ARCHIVED","course_cohort_id":"c-1"}}
                """.formatted(UUID.randomUUID(), user.getId());

        listener.consume(unknownEvent);

        assertThat(repo.findById(user.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(processedEvents.count()).isEqualTo(processedBefore);
    }

    @Test
    void anUnknownEventVersionIsIgnoredSafely() {
        User user = pendingCourse("cv7@utn.edu.ar");
        long processedBefore = processedEvents.count();
        String unknownVersion = """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":2,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"tema-02-cursos-matricula",
                 "payload":{"student_id":"%s","validation_type":"ROSTER_MATCH","course_cohort_id":"c-1"}}
                """.formatted(UUID.randomUUID(), user.getId());

        listener.consume(unknownVersion);

        assertThat(repo.findById(user.getId()))
                .get().extracting(User::getAccountStatus).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(processedEvents.count()).isEqualTo(processedBefore);
    }
}

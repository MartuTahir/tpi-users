package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.HoldRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacyevents.PrivacyHoldEventsListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Retention holds: active only when every expected service acknowledged, and blocking erasure. */
@TestPropertySource(properties = "users.privacy.events.consume-enabled=true")
class RetentionHoldIT extends AbstractPrivacyIT {

    @Autowired PrivacyHoldEventsListener listener;
    @Autowired HoldRequestService holdRequests;

    @AfterEach
    void only_users_is_expected() {
        jdbc.update("DELETE FROM privacy_expected_services WHERE service = 'course'");
    }

    private Resp place(User admin, User person) {
        Map<String, Object> body = new HashMap<>();
        body.put("user_id", person.getId().toString());
        body.put("reason_code", "LEGAL_PROCEEDING");
        body.put("justification", "court order 123");
        body.put("confirmation", confirmation());
        return call("POST", "/api/users/admin/privacy/retention-holds", admin, body);
    }

    private Resp decide(User admin, String path, String message) {
        return call("POST", "/api/users/admin/privacy/" + path, admin,
                Map.of("message", message, "confirmation", confirmation()));
    }

    private String approvedErasure(User person, User admin) {
        String id = fileRequest(person, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        return id;
    }

    private Resp execute(String id, User admin) {
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        return call("POST", "/api/users/admin/privacy/data-requests/" + id + "/execute", admin,
                Map.of("confirmation", confirmation));
    }

    private static String ack(String producer, String holdId) {
        return """
               {"event_id":"%s","event_type":"RETENTION_HOLD_ACKNOWLEDGED","event_version":1,
                "timestamp":"2026-11-08T12:00:00Z","producer":"%s",
                "payload":{"hold_id":"%s","hold_event":"PLACED"}}
               """.formatted(UUID.randomUUID(), producer, holdId);
    }

    private static String holdRequested(String producer, UUID userId) {
        return """
               {"event_id":"%s","event_type":"RETENTION_HOLD_REQUESTED","event_version":1,
                "timestamp":"2026-11-08T12:00:00Z","producer":"%s",
                "payload":{"user_id":"%s","reason_code":"DISPUTE"}}
               """.formatted(UUID.randomUUID(), producer, userId);
    }

    private void courseIsExpected() {
        jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) "
                + "VALUES ('course', TRUE, TRUE, NOW(6)) ON DUPLICATE KEY UPDATE integrated = TRUE, enabled = TRUE");
    }

    @Test
    void a_hold_is_placing_until_every_expected_service_acknowledged_and_blocks_the_erasure() {
        courseIsExpected();
        Organization org = organization("hold-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String requestId = approvedErasure(student, admin);

        Resp placed = place(admin, student);

        assertThat(placed.status()).isEqualTo(200);
        assertThat(placed.body().path("status").asText()).isEqualTo("PLACING");
        assertThat(execute(requestId, admin).code()).isEqualTo("USERS_DATA_REQUEST_INVALID_STATE");

        listener.consume(ack("course-service", placed.body().path("id").asText()));

        assertThat(jdbc.queryForObject("SELECT status FROM retention_holds WHERE id = ?", String.class,
                placed.body().path("id").asText())).isEqualTo("ACTIVE");
    }

    @Test
    void releasing_a_hold_reissues_the_blocked_execution_with_a_new_id() {
        Organization org = organization("hold-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String requestId = approvedErasure(student, admin);
        Resp placed = place(admin, student);
        assertThat(placed.body().path("status").asText()).isEqualTo("ACTIVE");

        assertThat(execute(requestId, admin).status()).isEqualTo(200);
        String blocked = jdbc.queryForObject("SELECT id FROM privacy_executions WHERE data_request_id = ?",
                String.class, requestId);
        assertThat(jdbc.queryForObject("SELECT status FROM privacy_executions WHERE id = ?", String.class,
                blocked)).isEqualTo("BLOCKED_BY_HOLD");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, student.getId().toString())).isZero();

        Resp released = decide(admin, "retention-holds/" + placed.body().path("id").asText() + "/release",
                "order lifted");

        assertThat(released.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT status FROM privacy_executions WHERE id = ?", String.class,
                blocked)).isEqualTo("SUPERSEDED");
        assertThat(jdbc.queryForObject("SELECT status FROM privacy_executions WHERE supersedes_id = ?",
                String.class, blocked)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, student.getId().toString())).isEqualTo(1);
    }

    @Test
    void only_an_administrator_of_the_scope_can_hold_a_person() {
        Organization org = organization("hold-c");
        Organization foreign = organization("hold-d");
        User student = person(org, Role.STUDENT);
        User stranger = person(foreign, Role.ADMIN);

        Resp denied = place(stranger, student);

        assertThat(denied.status()).isEqualTo(404);
    }

    @Test
    void a_hold_request_from_a_service_becomes_a_task_and_can_be_accepted_rejected_or_expire() {
        Organization org = organization("hold-e");
        User admin = person(org, Role.ADMIN);
        User one = person(org, Role.STUDENT);
        User two = person(org, Role.STUDENT);
        User three = person(org, Role.STUDENT);

        listener.consume(holdRequested("tpi-course", one.getId()));
        listener.consume(holdRequested("tpi-course", two.getId()));
        listener.consume(holdRequested("tpi-course", three.getId()));

        String first = jdbc.queryForObject("SELECT id FROM retention_hold_requests WHERE user_id = ?",
                String.class, one.getId().toString());
        String second = jdbc.queryForObject("SELECT id FROM retention_hold_requests WHERE user_id = ?",
                String.class, two.getId().toString());
        String third = jdbc.queryForObject("SELECT id FROM retention_hold_requests WHERE user_id = ?",
                String.class, three.getId().toString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks WHERE task_type = "
                + "'HOLD_REQUEST_REVIEW' AND reference_id = ?", Integer.class, first)).isEqualTo(1);

        assertThat(decide(admin, "retention-hold-requests/" + first + "/accept", "needed").status()).isEqualTo(200);
        assertThat(decide(admin, "retention-hold-requests/" + second + "/reject", "no basis").status())
                .isEqualTo(200);
        jdbc.update("UPDATE retention_hold_requests SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 DAY) "
                + "WHERE id = ?", third);
        holdRequests.expireDue();

        assertThat(jdbc.queryForObject("SELECT status FROM retention_hold_requests WHERE id = ?",
                String.class, first)).isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM retention_holds WHERE user_id = ? AND "
                + "status = 'ACTIVE'", Integer.class, one.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM retention_hold_requests WHERE id = ?",
                String.class, second)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT status FROM retention_hold_requests WHERE id = ?",
                String.class, third)).isEqualTo("EXPIRED");
        assertThat(decide(admin, "retention-hold-requests/" + first + "/accept", "again").status())
                .isEqualTo(409);
    }
}

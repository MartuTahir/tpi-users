package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyEventsListener;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The answers of the other services on privacy.events. The listener is invoked
 * directly, as the other listener ITs do: the IT context has no broker.
 */
@TestPropertySource(properties = "users.privacy.events.consume-enabled=true")
class PrivacyEventsBrokerIT extends AbstractPrivacyIT {

    @Autowired PrivacyEventsListener listener;
    @Autowired PrivacyExecutionService execution;

    @BeforeEach
    void course_is_integrated() {
        jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) "
                + "VALUES ('course', TRUE, TRUE, NOW(6)) ON DUPLICATE KEY UPDATE integrated = TRUE, enabled = TRUE");
    }

    @AfterEach
    void course_is_not() {
        jdbc.update("DELETE FROM privacy_expected_services WHERE service = 'course'");
    }

    private String openExecution(User person, User admin) {
        String id = fileRequest(person, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        assertThat(call("POST", path + "/execute", admin, Map.of("confirmation", confirmation)).status())
                .isEqualTo(200);
        return jdbc.queryForObject("SELECT id FROM privacy_executions WHERE data_request_id = ?",
                String.class, id);
    }

    private String status(String executionId) {
        return jdbc.queryForObject("SELECT status FROM privacy_executions WHERE id = ?", String.class,
                executionId);
    }

    private static String confirmed(String producer, String executionId, String status) {
        return """
               {"event_id":"%s","event_type":"USER_ERASURE_CONFIRMED","event_version":1,
                "timestamp":"2026-11-08T12:00:00Z","producer":"%s",
                "payload":{"execution_id":"%s","phase":"EXECUTION","status":"%s","counts":{"rows":3}}}
               """.formatted(UUID.randomUUID(), producer, executionId, status);
    }

    @Test
    void an_execution_waits_for_every_expected_service_and_closes_when_all_answered() {
        Organization org = organization("events-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String executionId = openExecution(student, admin);
        assertThat(status(executionId)).isEqualTo("OPEN");

        listener.consume(confirmed("tpi-course", executionId, "EXECUTED"));

        assertThat(status(executionId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, student.getId().toString())).isEqualTo(1);
    }

    @Test
    void a_repeated_answer_changes_nothing_and_an_unknown_producer_is_poison() {
        Organization org = organization("events-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String executionId = openExecution(student, admin);
        String answer = confirmed("course-service", executionId, "EXECUTED");

        listener.consume(answer);
        listener.consume(answer);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_execution_responses WHERE "
                + "execution_id = ? AND service = 'course'", Integer.class, executionId)).isEqualTo(1);
        assertThatThrownBy(() -> listener.consume(confirmed("market-service", executionId, "EXECUTED")))
                .isInstanceOf(PrivacyEventPoisonException.class);
        assertThatThrownBy(() -> listener.consume(confirmed("users-service", executionId, "EXECUTED")))
                .isInstanceOf(PrivacyEventPoisonException.class);
        assertThatThrownBy(() -> listener.consume(confirmed("course", UUID.randomUUID().toString(), "EXECUTED")))
                .isInstanceOf(PrivacyEventPoisonException.class);
        assertThatThrownBy(() -> listener.consume(confirmed("course", executionId, "WHATEVER")))
                .isInstanceOf(PrivacyEventPoisonException.class);
    }

    @Test
    void a_partial_or_failed_answer_needs_attention() {
        Organization org = organization("events-c");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String executionId = openExecution(student, admin);

        listener.consume(confirmed("course", executionId, "PARTIAL"));

        assertThat(status(executionId)).isEqualTo("ATTENTION");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks WHERE task_type = "
                + "'EXECUTION_ATTENTION' AND reference_id = (SELECT data_request_id FROM privacy_executions "
                + "WHERE id = ?)", Integer.class, executionId)).isEqualTo(1);
    }

    @Test
    void a_silent_service_gets_the_same_order_three_times_and_then_times_out() {
        Organization org = organization("events-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String executionId = openExecution(student, admin);

        for (int i = 0; i < PrivacyExecutionService.MAX_RESENDS; i++) {
            execution.sweepTimeouts(Duration.ZERO);
        }

        assertThat(jdbc.queryForObject("SELECT resend_count FROM privacy_executions WHERE id = ?",
                Integer.class, executionId)).isEqualTo(PrivacyExecutionService.MAX_RESENDS);
        assertThat(status(executionId)).isEqualTo("OPEN");

        execution.sweepTimeouts(Duration.ZERO);

        assertThat(jdbc.queryForObject("SELECT status FROM privacy_execution_responses WHERE execution_id = ? "
                + "AND service = 'course'", String.class, executionId)).isEqualTo("TIMED_OUT");
        assertThat(status(executionId)).isEqualTo("ATTENTION");
    }
}

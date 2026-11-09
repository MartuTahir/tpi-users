package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.InactivityListener;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.InactivityService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Inactivity: no erasure without a delivered warning that expired with no sign-in. */
@TestPropertySource(properties = "users.privacy.events.consume-enabled=true")
class InactivityIT extends AbstractPrivacyIT {

    @Autowired InactivityService inactivity;
    @Autowired InactivityListener listener;

    private User oldStudent(Organization org) {
        User student = person(org, Role.STUDENT);
        jdbc.update("UPDATE users SET created_at = DATE_SUB(NOW(6), INTERVAL 400 DAY) WHERE id = ?",
                student.getId().toString());
        return student;
    }

    private static String delivered(String producer, String warningId, String status) {
        return """
               {"event_id":"%s","event_type":"INACTIVITY_WARNING_DELIVERED","event_version":1,
                "timestamp":"2026-11-08T12:00:00Z","producer":"%s",
                "payload":{"warning_id":"%s","delivery_status":"%s"}}
               """.formatted(UUID.randomUUID(), producer, warningId, status);
    }

    private String warningOf(User user) {
        return jdbc.queryForObject("SELECT id FROM inactivity_warnings WHERE user_id = ?", String.class,
                user.getId().toString());
    }

    @Test
    void only_a_delivered_warning_that_expired_without_a_sign_in_leads_to_a_batch() {
        Organization org = organization("inactive-a");
        User admin = person(org, Role.ADMIN);

        User silent = oldStudent(org);
        User bounced = oldStudent(org);
        User returned = oldStudent(org);
        person(org, Role.STUDENT);
        Resp found = call("GET", "/api/users/admin/privacy/inactivity/preview?days=90", admin, null);
        assertThat(found.body().toString()).contains(silent.getId().toString())
                .doesNotContain(admin.getId().toString());

        Resp warned = call("POST", "/api/users/admin/privacy/inactivity/warnings", admin,
                Map.of("days", 90, "confirmation", confirmation()));

        assertThat(warned.body().path("issued").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(call("GET", "/api/users/admin/privacy/inactivity/preview?days=90", admin, null).body()
                .toString()).doesNotContain(silent.getId().toString());
        listener.consume(delivered("notifications-service", warningOf(silent), "SENT"));
        listener.consume(delivered("notifications-service", warningOf(bounced), "BOUNCED"));
        listener.consume(delivered("notifications-service", warningOf(returned), "SENT"));
        assertThatThrownBy(() -> listener.consume(delivered("course-service", warningOf(silent), "SENT")))
                .isInstanceOf(PrivacyEventPoisonException.class);
        jdbc.update("UPDATE inactivity_warnings SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 DAY) WHERE scope_key = ?",
                org.getId().toString());
        jdbc.update("INSERT INTO login_history (id, user_id, logged_in_at, ip_address, created_at, updated_at, "
                + "lock_version) VALUES (?, ?, NOW(6), '127.0.0.1', NOW(6), NOW(6), 0)", UUID.randomUUID().toString(),
                returned.getId().toString());

        inactivity.expireDue();

        assertThat(status(silent)).isEqualTo("EXPIRED");
        assertThat(status(bounced)).isEqualTo("ISSUED");
        assertThat(status(returned)).isEqualTo("CANCELLED");
        Resp batch = call("POST", "/api/users/admin/privacy/inactivity/batches", admin,
                Map.of("confirmation", confirmation()));
        assertThat(batch.status()).isEqualTo(200);
        assertThat(batch.body().path("kind").asText()).isEqualTo("INACTIVITY");
        assertThat(batch.body().path("members")).hasSize(1);
        assertThat(batch.body().path("members").get(0).path("user_id").asText()).isEqualTo(silent.getId().toString());
        assertThat(status(silent)).isEqualTo("BATCHED");
    }

    @Test
    void without_an_expired_delivered_warning_there_is_nothing_to_batch() {
        Organization org = organization("inactive-b");
        User admin = person(org, Role.ADMIN);
        oldStudent(org);
        call("POST", "/api/users/admin/privacy/inactivity/warnings", admin,
                Map.of("days", 90, "confirmation", confirmation()));

        Resp batch = call("POST", "/api/users/admin/privacy/inactivity/batches", admin,
                Map.of("confirmation", confirmation()));

        assertThat(batch.status()).isEqualTo(400);
    }

    private String status(User user) {
        return jdbc.queryForObject("SELECT status FROM inactivity_warnings WHERE user_id = ?", String.class,
                user.getId().toString());
    }
}

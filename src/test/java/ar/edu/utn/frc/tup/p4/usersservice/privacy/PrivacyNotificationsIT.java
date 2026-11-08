package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The person is told at each step, admins get a task, nothing travels with a name or e-mail. */
class PrivacyNotificationsIT extends AbstractPrivacyIT {

    @Autowired PrivacyEventPublisher events;

    private List<String> heldTypes(String userId) {
        return jdbc.queryForList("SELECT event_type FROM privacy_pending_events WHERE message_key = ? "
                + "OR payload LIKE ? ORDER BY created_at", String.class, userId, "%" + userId + "%");
    }

    @Test
    void the_person_is_told_at_each_step_and_events_wait_while_the_topic_is_off() {
        Organization org = organization("note-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ERASURE", "reason").body().path("id").asText();
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", admin,
                withConfirmation(Map.of()));
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/decision", admin,
                withConfirmation(Map.of("decision", "REJECT", "norm", "art. 17")));

        List<String> held = heldTypes(student.getId().toString());

        assertThat(held).contains("DATA_RIGHTS_REQUEST_RECEIVED", "DATA_RIGHTS_REQUEST_IDENTITY_VERIFIED",
                "DATA_RIGHTS_REQUEST_REJECTED");
        assertThat(jdbc.queryForList("SELECT status FROM privacy_pending_events WHERE message_key = ?",
                String.class, student.getId().toString())).containsOnly("PENDING_PUBLICATION");
        assertThat(events.releasePending()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE destination_topic = "
                + "'privacy.events' AND message_key = ?", Integer.class, student.getId().toString())).isZero();
    }

    @Test
    void the_person_and_the_admins_get_a_mail_through_the_existing_channel() {
        Organization org = organization("note-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);

        fileRequest(student, "ACCESS", null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = "
                + "'EMAIL_PRIVACY_REQUEST_UPDATE' AND aggregate_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = "
                + "'EMAIL_PRIVACY_TASK_NOTICE' AND aggregate_id = ?", Integer.class,
                admin.getId().toString())).isEqualTo(1);
    }

    @Test
    void the_task_goes_to_the_right_admins_only_and_closes_for_the_others() {
        Organization org = organization("note-c");
        User student = person(org, Role.STUDENT);
        User first = person(org, Role.ADMIN);
        User second = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();

        assertThat(call("GET", "/api/users/admin/privacy/tasks", first, null).body()
                .path("open_count").asInt()).isEqualTo(1);
        assertThat(call("GET", "/api/users/admin/privacy/tasks", second, null).body()
                .path("open_count").asInt()).isEqualTo(1);
        String issued = jdbc.queryForObject("SELECT payload FROM privacy_pending_events WHERE "
                + "event_type = 'PRIVACY_TASK_ISSUED' AND payload LIKE ?", String.class, "%" + id + "%");
        assertThat(issued).contains(first.getId().toString()).contains(second.getId().toString())
                .doesNotContain(student.getId().toString() + "\"]");
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", first,
                withConfirmation(Map.of()));
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/decision", first,
                withConfirmation(Map.of("decision", "REJECT", "norm", "art. 17")));

        assertThat(call("GET", "/api/users/admin/privacy/tasks", second, null).body()
                .path("open_count").asInt()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE "
                + "event_type = 'PRIVACY_TASK_COMPLETED' AND payload LIKE ?", Integer.class,
                "%" + id + "%")).isEqualTo(1);
    }

    @Test
    void a_peer_request_notifies_every_super_admin_except_the_requester() {
        User requester = superAdmin();
        User peerOne = superAdmin();
        User peerTwo = superAdmin();

        String id = fileRequest(requester, "ACCESS", null).body().path("id").asText();

        String issued = jdbc.queryForObject("SELECT payload FROM privacy_pending_events WHERE "
                + "event_type = 'PRIVACY_TASK_ISSUED' AND payload LIKE ?", String.class, "%" + id + "%");
        assertThat(issued).contains(peerOne.getId().toString()).contains(peerTwo.getId().toString())
                .contains("PEER_REVIEW");
        assertThat(issued.split("recipient_user_ids")[1]).doesNotContain(requester.getId().toString());
    }

    @Test
    void no_event_carries_a_name_an_email_or_a_student_number() {
        Organization org = organization("note-d");
        User student = person(org, Role.STUDENT);
        person(org, Role.ADMIN);

        fileRequest(student, "ACCESS", null);

        String all = String.join(" ", jdbc.queryForList("SELECT payload FROM privacy_pending_events "
                + "WHERE payload LIKE ?", String.class, "%" + student.getId() + "%"));
        assertThat(all).doesNotContain(student.getEmail()).doesNotContain(student.getFirstNames())
                .doesNotContain("first_names").doesNotContain("\"email\"");
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** With users.privacy.events.publish-enabled=true the events go straight to the outbox. */
@TestPropertySource(properties = "users.privacy.events.publish-enabled=true")
class PrivacyEventsPublishedIT extends AbstractPrivacyIT {

    @Test
    void events_are_written_to_the_privacy_topic_in_the_same_transaction() {
        Organization org = organization("pub-a");
        User student = person(org, Role.STUDENT);
        person(org, Role.ADMIN);

        Resp created = fileRequest(student, "ACCESS", null);

        assertThat(created.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE destination_topic = "
                + "'privacy.events' AND event_type = 'DATA_RIGHTS_REQUEST_RECEIVED' AND message_key = ?",
                Integer.class, student.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE message_key = ?",
                Integer.class, student.getId().toString())).isZero();
        String payload = jdbc.queryForObject("SELECT payload FROM outbox_events WHERE event_type = "
                + "'DATA_RIGHTS_REQUEST_RECEIVED' AND message_key = ?", String.class,
                student.getId().toString());
        assertThat(payload).contains("\"event_version\": 1").contains("\"request_number\"")
                .contains(org.getId().toString()).doesNotContain(student.getEmail());
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseValidationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** USER_UPSERTED is published when an account becomes ACTIVE or changes role, never for an ADMIN. */
class UserUpsertedEventIT extends AbstractIntegrationTest {

    private static final String EVENT_TYPE = "USER_UPSERTED";
    private static final String COHORT_ID = "0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60";

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired UserService users;
    @Autowired UserRepository repo;
    @Autowired CourseValidationListener listener;

    private User saved(Role role, String prefix) {
        User u = User.createForOrganization(TUP_ID, "Sofía", "Gómez",
                prefix + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        return repo.saveAndFlush(u);
    }

    private String enrolled(UUID userId) {
        return """
               {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
                "timestamp":"2026-09-07T12:00:00Z","producer":"tema-02-cursos-matricula",
                "organization_id":"%s",
                "payload":{"enrollment_id":"%s","course_cohort_id":"%s","student_id":"%s",
                           "validation_type":"ROSTER_MATCH","enrolled_at":"2026-09-07T11:59:00Z"}}
               """.formatted(UUID.randomUUID(), TUP_ID, UUID.randomUUID(), COHORT_ID, userId);
    }

    @Test
    void aStudentActivatedByCourseValidationIsPublishedWithItsStateInSnakeCase() {
        User student = saved(Role.STUDENT, "upsert-student-");
        student.activate();
        repo.saveAndFlush(student);

        listener.consume(enrolled(student.getId()));

        OutboxEvent event = findOutboxEvent(student.getId(), EVENT_TYPE);
        assertThat(event.getDestinationTopic()).isEqualTo(USERS_TOPIC);
        assertThat(event.getMessageKey()).isEqualTo(student.getId().toString());
        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("user_id").asText()).isEqualTo(student.getId().toString());
        assertThat(payload.get("first_names").asText()).isEqualTo("Sofía");
        assertThat(payload.get("last_names").asText()).isEqualTo("Gómez");
        assertThat(payload.get("role").asText()).isEqualTo("STUDENT");
        assertThat(payload.get("account_status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void aRedeliveredCourseEventDoesNotPublishTwice() {
        User student = saved(Role.STUDENT, "upsert-redelivery-");
        student.activate();
        repo.saveAndFlush(student);

        listener.consume(enrolled(student.getId()));
        listener.consume(enrolled(student.getId()));

        assertThat(countOutboxEvents(student.getId(), EVENT_TYPE)).isEqualTo(1);
    }

    @Test
    void aRoleChangePublishesTheNewRole() {
        User manager = saved(Role.GESTOR, "upsert-manager-");
        User professor = saved(Role.PROFESSOR, "upsert-professor-");

        users.changeRole(manager.getId(), professor.getId(), Role.GESTOR);

        JsonNode payload = outboxPayload(findOutboxEvent(professor.getId(), EVENT_TYPE));
        assertThat(payload.get("role").asText()).isEqualTo("GESTOR");
    }

    @Test
    void aFailedRoleChangePublishesNothing() {
        User manager = saved(Role.GESTOR, "upsert-denied-manager-");
        User student = saved(Role.STUDENT, "upsert-denied-student-");

        try {
            users.changeRole(manager.getId(), student.getId(), Role.PROFESSOR);
        } catch (RuntimeException expected) {
            // A GESTOR cannot touch a STUDENT: the transaction rolls back.
        }

        assertThat(countOutboxEvents(student.getId(), EVENT_TYPE)).isZero();
    }
}

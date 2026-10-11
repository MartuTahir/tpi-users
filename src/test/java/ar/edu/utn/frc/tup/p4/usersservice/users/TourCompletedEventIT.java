package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** TOUR_COMPLETED is published on the guided-tour transition, and only once. */
class TourCompletedEventIT extends AbstractIntegrationTest {

    @Autowired UserService users;
    @Autowired UserRepository repo;

    private User newStudent() {
        User u = User.create("Ana", "P", "tour-evt-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(u);
    }

    @Test
    void completingTheTourPublishesTourCompleted() {
        User u = newStudent();
        users.completeOnboarding(u.getId(), true);

        JsonNode payload = outboxPayload(findOutboxEvent(u.getId(), "TOUR_COMPLETED"));
        assertThat(payload.get("user_id").asText()).isEqualTo(u.getId().toString());
        assertThat(Instant.parse(payload.get("completed_at").asText())).isNotNull();
    }

    @Test
    void completingTheTourTwicePublishesOnlyOnce() {
        User u = newStudent();
        users.completeOnboarding(u.getId(), true);
        users.completeOnboarding(u.getId(), true);

        assertThat(countOutboxEvents(u.getId(), "TOUR_COMPLETED")).isEqualTo(1);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminBootstrap;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs {@link AdminBootstrap} against the real Spring context, unlike
 * {@link AdminBootstrapTest}'s mocked collaborators: this is what actually
 * exercises the MANDATORY-propagation transaction {@link
 * ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher}
 * requires, and proves the event lands in the real outbox table.
 */
class AdminBootstrapIT extends AbstractIntegrationTest {

    // The test profile disables bootstrap by default (it would otherwise fire
    // for every other IT class); force it on for this class only.
    @DynamicPropertySource
    static void enableBootstrap(DynamicPropertyRegistry registry) {
        registry.add("users.bootstrap.enabled", () -> "true");
        registry.add("users.bootstrap.email", () -> "admin-bootstrap-it@frc.utn.edu.ar");
        registry.add("users.bootstrap.password", () -> "IT-Secret-Password-42!");
    }

    @Autowired AdminBootstrap bootstrap;
    @Autowired UserRepository repo;

    @BeforeEach
    void deactivate_existing_admins() {
        List<User> activeAdmins = repo.findByDeletedAtIsNullOrderByCreatedAtDesc().stream()
                .filter(user -> user.getRole() == Role.ADMIN)
                .toList();
        activeAdmins.forEach(User::deactivate);
        repo.saveAllAndFlush(activeAdmins);
    }

    @Test
    void initial_ADMIN_creation_publishes_an_ADMIN_BOOTSTRAP_CREATED_event() {
        bootstrap.run(null);

        User created = repo.findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List.of(Role.ADMIN))
                .stream().findFirst()
                .orElseThrow(() -> new AssertionError("Bootstrap did not create an ADMIN"));

        OutboxEvent event = findOutboxEvent(created.getId(), "ADMIN_BOOTSTRAP_CREATED");
        assertThat(event.getMessageKey()).isEqualTo(created.getId().toString());
        assertThat(event.getDestinationTopic()).isEqualTo("identity.audit.events");

        JsonNode envelope = outboxEnvelope(event);
        assertThat(envelope.get("event_type").asText()).isEqualTo("ADMIN_BOOTSTRAP_CREATED");
        assertThat(envelope.get("event_version").asInt()).isEqualTo(1);

        JsonNode payload = envelope.get("payload");
        assertThat(payload.get("user_id").asText()).isEqualTo(created.getId().toString());
        assertThat(payload.get("email").asText()).isEqualTo(created.getEmail());
    }
}

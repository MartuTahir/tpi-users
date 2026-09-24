package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Audit-event coverage of the whitelist admin actions (add/remove/resolve). */
class WhitelistServiceIT extends AbstractIntegrationTest {

    @Autowired WhitelistService whitelist;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper json;

    private UUID adminId() {
        User u = User.create("N", "A", "adm-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.ADMIN, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(u).getId();
    }

    private UUID professorId() {
        User u = User.create("N", "A", "prof-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.PROFESSOR, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(u).getId();
    }

    @Test
    void add_publishes_a_WHITELIST_ENTRY_ADDED_event() throws Exception {
        UUID actor = adminId();

        UUID entryId = whitelist.add(actor, "added@utn.edu.ar", "PROFESSOR");

        OutboxEvent event = outbox.findAll().stream()
                .filter(e -> entryId.equals(e.getAggregateId()))
                .filter(e -> "WHITELIST-ENTRY-ADDED".equals(e.getEventType()))
                .findFirst().orElseThrow(() ->
                        new AssertionError("No WHITELIST-ENTRY-ADDED event was written to the outbox"));

        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = json.readTree(event.getPayload()).get("payload");
        assertThat(payload.get("entryId").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("email").asText()).isEqualTo("added@utn.edu.ar");
        assertThat(payload.get("role").asText()).isEqualTo(Role.PROFESSOR.name());
        assertThat(payload.get("addedBy").asText()).isEqualTo(actor.toString());
    }

    @Test
    void remove_publishes_a_WHITELIST_ENTRY_REMOVED_event() throws Exception {
        UUID actor = adminId();
        UUID entryId = whitelist.add(actor, "removed@utn.edu.ar", "PROFESSOR");

        whitelist.remove(actor, entryId);

        OutboxEvent event = outbox.findAll().stream()
                .filter(e -> entryId.equals(e.getAggregateId()))
                .filter(e -> "WHITELIST-ENTRY-REMOVED".equals(e.getEventType()))
                .findFirst().orElseThrow(() ->
                        new AssertionError("No WHITELIST-ENTRY-REMOVED event was written to the outbox"));

        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = json.readTree(event.getPayload()).get("payload");
        assertThat(payload.get("entryId").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("removedBy").asText()).isEqualTo(actor.toString());
    }

    @Test
    void resolve_publishes_a_WHITELIST_REQUEST_RESOLVED_event() throws Exception {
        UUID admin = adminId();
        UUID professor = professorId();
        UUID requestId = whitelist.request(professor, "resolved@utn.edu.ar", "reason");

        whitelist.resolve(admin, requestId, true, null);

        OutboxEvent event = outbox.findAll().stream()
                .filter(e -> requestId.equals(e.getAggregateId()))
                .filter(e -> "WHITELIST-REQUEST-RESOLVED".equals(e.getEventType()))
                .findFirst().orElseThrow(() ->
                        new AssertionError("No WHITELIST-REQUEST-RESOLVED event was written to the outbox"));

        assertThat(event.getMessageKey()).isEqualTo(requestId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = json.readTree(event.getPayload()).get("payload");
        assertThat(payload.get("requestId").asText()).isEqualTo(requestId.toString());
        assertThat(payload.get("requestedEmail").asText()).isEqualTo("resolved@utn.edu.ar");
        assertThat(payload.get("approved").asBoolean()).isTrue();
        assertThat(payload.get("resolvedBy").asText()).isEqualTo(admin.toString());
    }
}

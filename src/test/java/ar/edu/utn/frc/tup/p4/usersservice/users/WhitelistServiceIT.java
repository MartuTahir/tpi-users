package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Audit-event coverage of the whitelist admin actions (add/remove/resolve). */
class WhitelistServiceIT extends AbstractIntegrationTest {

    @Autowired WhitelistService whitelist;
    @Autowired UserRepository repo;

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
    void add_publishes_a_WHITELIST_ENTRY_ADDED_event() {
        UUID actor = adminId();

        UUID entryId = whitelist.add(actor, "added@utn.edu.ar", "PROFESSOR");

        OutboxEvent event = findOutboxEvent(entryId, "WHITELIST-ENTRY-ADDED");
        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("entryId").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("email").asText()).isEqualTo("added@utn.edu.ar");
        assertThat(payload.get("role").asText()).isEqualTo(Role.PROFESSOR.name());
        assertThat(payload.get("addedBy").asText()).isEqualTo(actor.toString());
    }

    @Test
    void remove_publishes_a_WHITELIST_ENTRY_REMOVED_event() {
        UUID actor = adminId();
        UUID entryId = whitelist.add(actor, "removed@utn.edu.ar", "PROFESSOR");

        whitelist.remove(actor, entryId);

        OutboxEvent event = findOutboxEvent(entryId, "WHITELIST-ENTRY-REMOVED");
        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("entryId").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("removedBy").asText()).isEqualTo(actor.toString());
    }

    @Test
    void removing_an_already_removed_entry_does_not_republish_the_event() {
        UUID actor = adminId();
        UUID entryId = whitelist.add(actor, "double-removed@utn.edu.ar", "PROFESSOR");

        whitelist.remove(actor, entryId);
        assertThatThrownBy(() -> whitelist.remove(actor, entryId))
                .isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(entryId, "WHITELIST-ENTRY-REMOVED")).isEqualTo(1);
    }

    @Test
    void resolve_publishes_a_WHITELIST_REQUEST_RESOLVED_event() {
        UUID admin = adminId();
        UUID professor = professorId();
        UUID requestId = whitelist.request(professor, "resolved@utn.edu.ar", "reason");

        whitelist.resolve(admin, requestId, true, null);

        OutboxEvent event = findOutboxEvent(requestId, "WHITELIST-REQUEST-RESOLVED");
        assertThat(event.getMessageKey()).isEqualTo(requestId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("user-events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("requestId").asText()).isEqualTo(requestId.toString());
        assertThat(payload.get("requestedEmail").asText()).isEqualTo("resolved@utn.edu.ar");
        assertThat(payload.get("approved").asBoolean()).isTrue();
        assertThat(payload.get("resolvedBy").asText()).isEqualTo(admin.toString());
    }

    // ---- Role re-validated INSIDE the service, not only via @PreAuthorize ----
    // (a GESTOR is allowed everywhere here, same as ADMIN; only PROFESSOR/STUDENT are not).

    @Test
    void add_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID professor = professorId();
        assertThatThrownBy(() -> whitelist.add(professor, "blocked@utn.edu.ar", "PROFESSOR"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void remove_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID admin = adminId();
        UUID professor = professorId();
        UUID entryId = whitelist.add(admin, "removable@utn.edu.ar", "PROFESSOR");

        assertThatThrownBy(() -> whitelist.remove(professor, entryId))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void resolve_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID professor = professorId();
        UUID requestId = whitelist.request(professor, "resolve-blocked@utn.edu.ar", "reason");

        assertThatThrownBy(() -> whitelist.resolve(professor, requestId, true, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void list_rejects_a_caller_that_is_NOT_admin_or_manager() {
        assertThatThrownBy(() -> whitelist.list(professorId()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void listRequests_rejects_a_caller_that_is_NOT_admin_or_manager() {
        assertThatThrownBy(() -> whitelist.listRequests(professorId()))
                .isInstanceOf(ApiException.class);
    }
}

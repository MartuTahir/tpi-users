package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Erasing the last administrator is refused until there is a successor. */
class LastAdminErasureIT extends AbstractPrivacyIT {

    private String approve(User requester, User resolver, String prefix) {
        String id = fileRequest(requester, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/platform/privacy/data-requests/" + id;
        call("POST", path + "/review", resolver, withConfirmation(Map.of()));
        call("POST", path + "/decision", resolver, withConfirmation(Map.of("decision", "APPROVE")));
        return id;
    }

    private Resp execute(String id, User resolver) {
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        return call("POST", "/api/users/platform/privacy/data-requests/" + id + "/execute", resolver,
                Map.of("confirmation", confirmation));
    }

    @Test
    void the_only_administrator_of_an_organization_cannot_be_erased_until_there_is_a_successor() {
        Organization org = organization("last-a");
        User onlyAdmin = person(org, Role.ADMIN);
        User superAdmin = superAdmin();
        String id = approve(onlyAdmin, superAdmin, "a");

        Resp refused = execute(id, superAdmin);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("USERS_LAST_ORG_ADMIN");
        assertThat(jdbc.queryForObject("SELECT status FROM data_requests WHERE id = ?", String.class, id))
                .isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT anonymized_at FROM users WHERE id = ?", Object.class,
                onlyAdmin.getId().toString())).isNull();

        person(org, Role.ADMIN);
        Resp allowed = execute(id, superAdmin);

        assertThat(allowed.status()).isEqualTo(200);
        assertThat(allowed.body().path("status").asText()).isEqualTo("INFORMED");
    }

    @Test
    void a_super_admin_can_be_erased_while_another_remains() {
        User requester = superAdmin();
        User peer = superAdmin();
        String id = fileRequest(requester, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/platform/privacy/data-requests/" + id;
        call("POST", path + "/review", peer, withConfirmation(Map.of()));
        call("POST", path + "/decision", peer, withConfirmation(Map.of("decision", "APPROVE")));

        Resp executed = execute(id, peer);

        assertThat(executed.status()).isEqualTo(200);
    }
}

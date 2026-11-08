package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Who is asking: successors only for access, staff register but never resolve. */
class RequesterTypeIT extends AbstractPrivacyIT {

    private Resp file(User person, String type, String requesterType) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("requester_type", requesterType);
        body.put("reason", "reason");
        return call("POST", "/api/users/me/data-requests", person, withConfirmation(body));
    }

    @Test
    void a_universal_successor_may_only_request_access() {
        Organization org = organization("req-a");
        User person = person(org, Role.STUDENT);

        Resp erasure = file(person, "ERASURE", "HEIR");
        Resp access = file(person, "ACCESS", "HEIR");

        assertThat(erasure.status()).isEqualTo(403);
        assertThat(erasure.code()).isEqualTo("USERS_DATA_REQUEST_REQUESTER_NOT_ALLOWED");
        assertThat(access.status()).isEqualTo(201);
        assertThat(access.body().path("requester_type").asText()).isEqualTo("HEIR");
    }

    @Test
    void a_representative_and_an_attorney_may_ask_for_anything() {
        Organization org = organization("req-b");
        User person = person(org, Role.STUDENT);

        assertThat(file(person, "ERASURE", "LEGAL_REPRESENTATIVE").status()).isEqualTo(201);
        assertThat(file(person, "OBJECTION", "ATTORNEY").status()).isEqualTo(201);
    }

    @Test
    void staff_log_a_written_request_from_its_declared_date_and_cannot_resolve_it() {
        Organization org = organization("req-c");
        User student = person(org, Role.STUDENT);
        User staff = person(org, Role.PROFESSOR);
        Instant received = Instant.now().minus(8, ChronoUnit.DAYS);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", student.getId().toString());
        body.put("type", "ACCESS");
        body.put("declared_received_at", received.toString());
        body.put("contact", "heir@example.org +54 351 555 0000");

        Resp logged = call("POST", "/api/users/staff/privacy/data-requests", staff,
                withConfirmation(body));

        assertThat(logged.status()).isEqualTo(201);
        assertThat(logged.body().path("channel").asText()).isEqualTo("STAFF_WRITTEN");
        assertThat(Instant.parse(logged.body().path("due_at").asText()))
                .isBefore(Instant.now().plus(3, ChronoUnit.DAYS));
        String id = logged.body().path("id").asText();
        assertThat(call("POST", "/api/users/admin/privacy/data-requests/" + id + "/decision", staff,
                withConfirmation(Map.of("decision", "APPROVE"))).status()).isEqualTo(403);
        assertThat(call("GET", "/api/users/admin/privacy/data-requests/paged", staff, null).status())
                .isEqualTo(403);
        byte[] stored = jdbc.queryForObject("SELECT contact_enc FROM data_request_contacts "
                + "WHERE data_request_id = ?", byte[].class, id);
        assertThat(new String(stored, java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain("heir@example.org").doesNotContain("555");
    }

    @Test
    void staff_cannot_log_a_request_for_someone_outside_their_organization_or_for_themselves() {
        Organization org = organization("req-d");
        Organization other = organization("req-e");
        User staff = person(org, Role.PROFESSOR);
        User outsider = person(other, Role.STUDENT);

        Resp foreign = call("POST", "/api/users/staff/privacy/data-requests", staff,
                withConfirmation(Map.of("user_id", outsider.getId().toString(), "type", "ACCESS")));
        Resp self = call("POST", "/api/users/staff/privacy/data-requests", staff,
                withConfirmation(Map.of("user_id", staff.getId().toString(), "type", "ACCESS")));

        assertThat(foreign.status()).isEqualTo(404);
        assertThat(self.status()).isEqualTo(400);
    }
}

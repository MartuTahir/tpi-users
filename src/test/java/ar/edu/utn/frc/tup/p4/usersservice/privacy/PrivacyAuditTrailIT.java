package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Every action and every sensitive read leaves an entry, per organization, with no personal data. */
class PrivacyAuditTrailIT extends AbstractPrivacyIT {

    private List<String> actions(Organization org) {
        return jdbc.queryForList("SELECT action FROM privacy_audit_entries WHERE chain_key = ? ORDER BY seq",
                String.class, "audit:" + org.getId());
    }

    @Test
    void every_action_and_every_sensitive_read_leaves_an_entry() {
        Organization org = organization("trail-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ERASURE", "reason").body().path("id").asText();
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", admin,
                withConfirmation(Map.of()));
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/decision", admin,
                withConfirmation(Map.of("decision", "APPROVE")));
        call("GET", "/api/users/admin/privacy/data-requests/" + id, admin, null);
        call("POST", "/api/users/admin/privacy/elevation", admin, withConfirmation(Map.of()));
        call("GET", "/api/users/admin/privacy/data-requests/" + id, admin, null);

        assertThat(actions(org)).contains("REQUEST_CREATED", "IDENTITY_VERIFIED", "REVIEW_STARTED",
                "DECISION_APPROVE");
        List<String> reads = jdbc.queryForList("SELECT action FROM privacy_access_log WHERE chain_key = ?",
                String.class, "access:" + org.getId());
        assertThat(reads).contains("REQUEST_DETAIL_READ", "REQUEST_IDENTITY_READ");
        List<String> timeline = jdbc.queryForList("SELECT event FROM data_request_log WHERE "
                + "data_request_id = ? ORDER BY seq", String.class, id);
        assertThat(timeline).contains("RECEIVED", "IDENTITY_VERIFIED", "IN_REVIEW", "DECIDED_APPROVE");
    }

    @Test
    void my_movements_lists_what_the_admin_did() {
        Organization org = organization("trail-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User other = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", admin,
                withConfirmation(Map.of()));

        String mine = call("GET", "/api/users/admin/privacy/audit/mine", admin, null).body().toString();
        String theirs = call("GET", "/api/users/admin/privacy/audit/mine", other, null).body().toString();

        assertThat(mine).contains("REVIEW_STARTED");
        assertThat(theirs).doesNotContain("REVIEW_STARTED");
    }

    @Test
    void an_organization_never_sees_the_audit_of_another() {
        Organization orgA = organization("trail-c");
        Organization orgB = organization("trail-d");
        User studentA = person(orgA, Role.STUDENT);
        User adminA = person(orgA, Role.ADMIN);
        User adminB = person(orgB, Role.ADMIN);
        fileRequest(studentA, "ACCESS", null);

        String a = call("GET", "/api/users/admin/privacy/audit/paged", adminA, null).body().toString();
        String b = call("GET", "/api/users/admin/privacy/audit/paged", adminB, null).body().toString();

        assertThat(a).contains("REQUEST_CREATED");
        assertThat(b).doesNotContain("REQUEST_CREATED");
    }

    @Test
    void entries_hold_no_personal_data_and_justifications_are_encrypted() {
        Organization org = organization("trail-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ERASURE", "my private reason xyz").body().path("id").asText();
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", admin,
                withConfirmation(Map.of()));
        call("POST", "/api/users/admin/privacy/data-requests/" + id + "/decision", admin,
                withConfirmation(Map.of("decision", "REJECT", "norm", "art. 17",
                        "justification", "secret justification abc")));

        String everything = String.join(" ", jdbc.queryForList("SELECT CONCAT_WS(' ', action, actor_id, "
                + "subject_user_id, scope, details, justification_id) FROM privacy_audit_entries "
                + "WHERE chain_key = ?", String.class, "audit:" + org.getId()));
        assertThat(everything).doesNotContain(student.getEmail()).doesNotContain("secret justification")
                .doesNotContain("my private reason");
        List<byte[]> sealed = jdbc.query("SELECT ciphertext FROM privacy_audit_justifications "
                + "WHERE scope_key = ?", (rs, row) -> rs.getBytes(1), org.getId().toString());
        assertThat(sealed).isNotEmpty();
        sealed.forEach(bytes -> assertThat(new String(bytes, StandardCharsets.ISO_8859_1))
                .doesNotContain("secret").doesNotContain("private reason"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE chain_key = ? "
                + "AND justification_id IS NOT NULL AND justification_hash IS NOT NULL", Integer.class,
                "audit:" + org.getId())).isPositive();
    }

    @Test
    void the_chains_of_the_organization_verify() {
        Organization org = organization("trail-f");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        fileRequest(student, "ACCESS", null);

        Resp verify = call("GET", "/api/users/admin/privacy/audit/verify", admin, null);

        assertThat(verify.status()).isEqualTo(200);
        verify.body().forEach(chain -> assertThat(chain.path("intact").asBoolean()).isTrue());
    }
}

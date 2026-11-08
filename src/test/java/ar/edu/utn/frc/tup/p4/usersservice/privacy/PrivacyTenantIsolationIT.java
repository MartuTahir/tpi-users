package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Calendar, template, chains and inboxes of one organization never leak into another. */
class PrivacyTenantIsolationIT extends AbstractPrivacyIT {

    @Test
    void each_organization_has_its_own_calendar_and_so_its_own_deadline() {
        Organization orgA = organization("iso-a");
        Organization orgB = organization("iso-b");
        User adminA = person(orgA, Role.ADMIN);
        User adminB = person(orgB, Role.ADMIN);
        User studentA = person(orgA, Role.STUDENT);
        User studentB = person(orgB, Role.STUDENT);
        // Four business days off in A only: the same request is due later there.
        java.time.LocalDate monday = java.time.LocalDate.now().plusDays(1);
        List<Map<String, Object>> days = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            days.add(Map.of("day", monday.plusDays(i).toString(), "description", "closed"));
        }
        assertThat(call("PUT", "/api/users/admin/privacy/calendar", adminA,
                withConfirmation(Map.of("days", days))).status()).isEqualTo(200);

        Instant dueA = Instant.parse(fileRequest(studentA, "UPDATE", null).body().path("due_at").asText());
        Instant dueB = Instant.parse(fileRequest(studentB, "UPDATE", null).body().path("due_at").asText());

        assertThat(dueA).isAfter(dueB.plus(java.time.Duration.ofDays(10)));
        assertThat(call("GET", "/api/users/admin/privacy/calendar", adminB, null).body()
                .path("days")).isEmpty();
    }

    @Test
    void templates_and_profiles_are_per_organization() {
        Organization orgA = organization("iso-c");
        Organization orgB = organization("iso-d");
        User adminA = person(orgA, Role.ADMIN);
        User adminB = person(orgB, Role.ADMIN);
        call("PUT", "/api/users/admin/privacy/retention/template", adminA, withConfirmation(Map.of(
                "terms", List.of(Map.of("data_key", "users.activity", "term_days", 77)))));
        call("POST", "/api/users/admin/privacy/retention/template/publish", adminA,
                withConfirmation(Map.of()));

        String a = call("GET", "/api/users/admin/privacy/retention/template", adminA, null).body().toString();
        String b = call("GET", "/api/users/admin/privacy/retention/template", adminB, null).body().toString();

        assertThat(a).contains("\"term_days\":77");
        assertThat(b).doesNotContain("\"term_days\":77");
    }

    @Test
    void inboxes_chains_and_detail_never_cross_organizations() {
        Organization orgA = organization("iso-e");
        Organization orgB = organization("iso-f");
        User studentA = person(orgA, Role.STUDENT);
        User adminA = person(orgA, Role.ADMIN);
        User adminB = person(orgB, Role.ADMIN);
        String id = fileRequest(studentA, "ACCESS", null).body().path("id").asText();

        assertThat(call("GET", "/api/users/admin/privacy/data-requests/paged", adminB, null).body()
                .path("total_elements").asInt()).isZero();
        assertThat(call("GET", "/api/users/admin/privacy/data-requests/paged", adminA, null).body()
                .path("total_elements").asInt()).isEqualTo(1);
        assertThat(call("GET", "/api/users/admin/privacy/data-requests/" + id, adminB, null).status())
                .isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE chain_key = ?",
                Integer.class, "audit:" + orgB.getId())).isZero();
        assertThat(call("GET", "/api/users/admin/privacy/tasks", adminB, null).body()
                .path("open_count").asInt()).isZero();
    }

    @Test
    void an_admin_header_for_another_organization_does_not_widen_the_scope() {
        Organization orgA = organization("iso-g");
        Organization orgB = organization("iso-h");
        User studentA = person(orgA, Role.STUDENT);
        User adminB = person(orgB, Role.ADMIN);
        String id = fileRequest(studentA, "ACCESS", null).body().path("id").asText();

        Resp forged = call("GET", "/api/users/admin/privacy/data-requests/" + id, adminB, orgA.getId(), null);

        assertThat(forged.status()).isNotEqualTo(200);
    }
}

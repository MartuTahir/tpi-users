package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Floors, drafts, publishing and the second approver of retention templates. */
class RetentionTemplateIT extends AbstractPrivacyIT {

    private static final String TEMPLATE = "/api/users/admin/privacy/retention/template";

    private Resp draft(User admin, String dataKey, int days, String justification) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("terms", List.of(Map.of("data_key", dataKey, "term_days", days)));
        if (justification != null) {
            body.put("justification", justification);
        }
        return call("PUT", TEMPLATE, admin, withConfirmation(body));
    }

    @Test
    void the_floors_refuse_a_zero_a_term_below_the_minimum_and_a_longer_fixed_term() {
        Organization org = organization("ret-a");
        User admin = person(org, Role.ADMIN);

        Resp zero = draft(admin, "users.activity", 0, null);
        Resp below = draft(admin, "users.activity", 20, null);
        Resp longerFixed = draft(admin, "users.login_history", 31, null);
        Resp shorterFixed = draft(admin, "users.login_history", 10, null);

        assertThat(zero.status()).isEqualTo(422);
        assertThat(zero.body().path("params").path("reason").asText()).isEqualTo("TERM_CANNOT_BE_ZERO");
        assertThat(below.body().path("params").path("reason").asText()).isEqualTo("BELOW_PLATFORM_FLOOR");
        assertThat(longerFixed.body().path("params").path("reason").asText())
                .isEqualTo("FIXED_TERM_ONLY_SHORTER");
        assertThat(shorterFixed.status()).isEqualTo(200);
    }

    @Test
    void a_valid_template_is_published_and_the_organization_points_to_it() {
        Organization org = organization("ret-b");
        User admin = person(org, Role.ADMIN);
        assertThat(draft(admin, "users.activity", 60, null).body().path("status").asText())
                .isEqualTo("DRAFT");

        Resp published = call("POST", TEMPLATE + "/publish", admin, withConfirmation(Map.of()));

        assertThat(published.status()).isEqualTo(200);
        assertThat(published.body().path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(published.body().path("terms").toString()).contains("\"term_days\":60");
        assertThat(jdbc.queryForObject("SELECT retention_template_version FROM organizations WHERE id = ?",
                Integer.class, org.getId().toString())).isEqualTo(1);
    }

    @Test
    void a_category_c_term_below_the_recommended_needs_a_justification_and_a_second_admin() {
        Organization org = organization("ret-c");
        User creator = person(org, Role.ADMIN);

        assertThat(draft(creator, "users.terms_acceptances", 1000, null).status()).isEqualTo(400);
        assertThat(draft(creator, "users.terms_acceptances", 700, "legal advice").status())
                .isEqualTo(422);
        assertThat(draft(creator, "users.terms_acceptances", 1000, "legal advice").status())
                .isEqualTo(200);

        Resp alone = call("POST", TEMPLATE + "/publish", creator, withConfirmation(Map.of()));
        assertThat(alone.status()).isEqualTo(409);
        assertThat(alone.code()).isEqualTo("USERS_RETENTION_SECOND_APPROVER_REQUIRED");

        User second = person(org, Role.ADMIN);
        Resp pending = call("POST", TEMPLATE + "/publish", creator, withConfirmation(Map.of()));
        assertThat(pending.body().path("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(call("GET", "/api/users/admin/privacy/tasks", second, null).body().toString())
                .contains("TEMPLATE_SECOND_APPROVAL");
        assertThat(call("POST", TEMPLATE + "/approve", creator, withConfirmation(Map.of())).status())
                .isEqualTo(403);

        Resp approved = call("POST", TEMPLATE + "/approve", second, withConfirmation(Map.of()));

        assertThat(approved.status()).isEqualTo(200);
        assertThat(approved.body().path("status").asText()).isEqualTo("PUBLISHED");
    }

    @Test
    void only_an_admin_with_the_permission_edits_templates() {
        Organization org = organization("ret-d");
        person(org, Role.ADMIN);
        User professor = person(org, Role.PROFESSOR);

        assertThat(draft(professor, "users.activity", 60, null).status()).isEqualTo(403);
    }

    @Test
    void platform_floors_are_read_and_changed_by_platform_only() {
        Organization org = organization("ret-e");
        User admin = person(org, Role.ADMIN);
        User superAdmin = superAdmin();

        assertThat(call("GET", "/api/users/platform/privacy/retention/floors", admin, null).status())
                .isEqualTo(403);
        Resp floors = call("GET", "/api/users/platform/privacy/retention/floors", superAdmin, null);
        assertThat(floors.body().toString()).contains("\"category\":\"C\"").contains("\"min_days\":730");
        Resp invalid = call("PUT", "/api/users/platform/privacy/retention/floors", superAdmin,
                withConfirmation(Map.of("floors", List.of(Map.of("category", "B", "min_days", 0,
                        "recommended_days", 183)))));
        assertThat(invalid.status()).isEqualTo(400);
    }
}

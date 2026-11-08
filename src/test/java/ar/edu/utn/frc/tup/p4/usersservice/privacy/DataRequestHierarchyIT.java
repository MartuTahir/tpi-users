package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyDeadlineScanner;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Who resolves what: the tier is fixed at creation and never escalates. */
class DataRequestHierarchyIT extends AbstractPrivacyIT {

    private static final String INBOX = "/api/users/admin/privacy/data-requests/paged";
    private static final String PLATFORM_INBOX = "/api/users/platform/privacy/data-requests/paged";

    @Autowired PrivacyDeadlineScanner scanner;

    private String ids(Resp page) {
        StringBuilder all = new StringBuilder();
        page.body().path("content").forEach(item -> all.append(item.path("id").asText()).append(' '));
        return all.toString();
    }

    @Test
    void a_student_request_goes_to_the_resolvers_of_their_organization() {
        Organization org = organization("hier-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User superAdmin = superAdmin();

        Resp created = fileRequest(student, "ACCESS", null);

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().path("resolution_tier").asText()).isEqualTo("ORGANIZATION");
        assertThat(created.body().path("status").asText()).isEqualTo("IDENTITY_VERIFIED");
        String id = created.body().path("id").asText();
        assertThat(ids(call("GET", INBOX, admin, null))).contains(id);
        assertThat(ids(call("GET", PLATFORM_INBOX, superAdmin, null))).doesNotContain(id);
        assertThat(call("GET", "/api/users/admin/privacy/tasks", admin, null).body()
                .path("open_count").asInt()).isEqualTo(1);
    }

    @Test
    void someone_with_the_permission_but_not_the_admin_role_cannot_resolve() {
        Organization org = organization("hier-b");
        User student = person(org, Role.STUDENT);
        person(org, Role.ADMIN);
        User professor = person(org, Role.PROFESSOR);
        jdbc.update("INSERT INTO user_permission_grants (user_id, permission_code, effect, "
                + "created_at) VALUES (?, 'users.data-requests.resolve', 'ALLOW', NOW(6))",
                professor.getId().toString());
        jdbc.update("INSERT INTO user_permission_grants (user_id, permission_code, effect, "
                + "created_at) VALUES (?, 'users.data-requests.read', 'ALLOW', NOW(6))",
                professor.getId().toString());
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();

        Resp attempt = call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review",
                professor, withConfirmation(java.util.Map.of()));

        assertThat(attempt.status()).isEqualTo(403);
    }

    @Test
    void an_organization_without_a_resolver_keeps_the_request_and_platform_hears_without_identity() {
        Organization org = organization("hier-c");
        User student = person(org, Role.STUDENT);
        User superAdmin = superAdmin();

        Resp created = fileRequest(student, "ERASURE", "I want out");

        assertThat(created.body().path("resolution_tier").asText()).isEqualTo("ORGANIZATION");
        String id = created.body().path("id").asText();
        Resp tasks = call("GET", "/api/users/platform/privacy/tasks", superAdmin, null);
        assertThat(tasks.body().toString()).contains("RESOLVER_UNAVAILABLE").contains(id);
        assertThat(tasks.body().toString()).doesNotContain(student.getEmail())
                .doesNotContain(student.getFirstNames());
    }

    @Test
    void an_overdue_request_stays_open_and_keeps_its_tier() {
        Organization org = organization("hier-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "RECTIFICATION", null).body().path("id").asText();
        jdbc.update("UPDATE data_requests SET due_at = DATE_SUB(NOW(6), INTERVAL 2 DAY) WHERE id = ?", id);

        scanner.scan();

        Resp detail = call("GET", "/api/users/admin/privacy/data-requests/" + id, admin, null);
        assertThat(detail.body().path("request").path("overdue").asBoolean()).isTrue();
        assertThat(detail.body().path("request").path("resolution_tier").asText())
                .isEqualTo("ORGANIZATION");
        assertThat(detail.body().path("request").path("status").asText()).isEqualTo("IDENTITY_VERIFIED");
        assertThat(call("GET", "/api/users/admin/privacy/tasks", admin, null).body().toString())
                .contains("\"urgent\":true");
    }

    @Test
    void a_request_of_an_organization_admin_goes_to_platform_and_is_hidden_from_colleagues() {
        Organization org = organization("hier-e");
        User admin = person(org, Role.ADMIN);
        User colleague = person(org, Role.ADMIN);
        User superAdmin = superAdmin();

        Resp created = fileRequest(admin, "ERASURE", "leaving");

        assertThat(created.body().path("resolution_tier").asText()).isEqualTo("PLATFORM");
        String id = created.body().path("id").asText();
        assertThat(ids(call("GET", INBOX, colleague, null))).doesNotContain(id);
        assertThat(call("GET", "/api/users/admin/privacy/data-requests/" + id, colleague, null)
                .status()).isEqualTo(404);
        assertThat(ids(call("GET", PLATFORM_INBOX, superAdmin, null))).contains(id);
        Integer inOrgChain = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries "
                + "WHERE chain_key = ? AND scope = ?", Integer.class,
                "audit:" + org.getId(), created.body().path("number").asText());
        assertThat(inOrgChain).isZero();
    }

    @Test
    void a_super_admin_request_goes_to_a_peer_and_nobody_resolves_their_own() {
        User first = superAdmin();
        User peer = superAdmin();

        Resp created = fileRequest(first, "ACCESS", null);

        assertThat(created.body().path("resolution_tier").asText()).isEqualTo("PLATFORM_PEER");
        String id = created.body().path("id").asText();
        assertThat(ids(call("GET", PLATFORM_INBOX, peer, null))).contains(id);
        assertThat(ids(call("GET", PLATFORM_INBOX, first, null))).doesNotContain(id);
        Resp own = call("POST", "/api/users/platform/privacy/data-requests/" + id + "/review", first,
                withConfirmation(java.util.Map.of()));
        assertThat(own.status()).isEqualTo(403);
        assertThat(own.code()).isEqualTo("USERS_DATA_REQUEST_OWN");
        assertThat(call("POST", "/api/users/platform/privacy/data-requests/" + id + "/review", peer,
                withConfirmation(java.util.Map.of())).status()).isEqualTo(200);
    }

    @Test
    void another_organization_cannot_see_the_request() {
        Organization orgA = organization("hier-f");
        Organization orgB = organization("hier-g");
        User student = person(orgA, Role.STUDENT);
        User adminB = person(orgB, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();

        assertThat(call("GET", "/api/users/admin/privacy/data-requests/" + id, adminB, null).status())
                .isEqualTo(404);
        assertThat(call("GET", "/api/users/me/data-requests/" + id, adminB, null).status())
                .isEqualTo(404);
    }

    @Test
    void a_platform_support_session_is_denied() {
        Organization org = organization("hier-h");
        User superAdmin = superAdmin();

        Resp inbox = call("GET", INBOX, superAdmin, org.getId(), null);

        assertThat(inbox.status()).isEqualTo(403);
        assertThat(UUID.fromString(org.getId().toString())).isNotNull();
    }
}

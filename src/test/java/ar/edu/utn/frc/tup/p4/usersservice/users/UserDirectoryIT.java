package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP boundary of {@code GET /api/users}. The service slice lives in
 * {@link AdminRulesIT}; this class pins the role the controller actually accepts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserDirectoryIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository repo;

    private final ObjectMapper json = new ObjectMapper();

    private UUID professor;
    private UUID gestor;
    private UUID student;
    private UUID admin;
    private UUID organizationId;

    @BeforeEach
    void seedUsers() {
        String slug = "dir" + UUID.randomUUID().toString().substring(0, 8);
        organizationId = organizations.save(Organization.create(slug, "Directory " + slug)).getId();
        professor = persistActive(Role.PROFESSOR);
        gestor = persistActive(Role.GESTOR);
        student = persistActive(Role.STUDENT);
        admin = persistActive(Role.ADMIN);
    }

    private UUID persistActive(Role role) {
        User u = User.createForOrganization(organizationId, "First", "Last",
                "dir-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        UUID id = repo.saveAndFlush(u).getId();
        packSeeder.seed();
        initialPacks.forRole(id, role);
        return id;
    }

    private HttpResponse<String> as(UUID userId, String role) throws IOException, InterruptedException {
        return as(userId, role, "/api/users");
    }

    private HttpResponse<String> as(UUID userId, String role, String path) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, userId.toString())
                        .header(IdentityHeaders.USER_ROLES, role)
                        .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void a_STUDENT_is_denied() throws Exception {
        HttpResponse<String> response = as(student, "STUDENT");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
    }

    @Test
    void a_PROFESSOR_sees_only_staff_accounts() throws Exception {
        HttpResponse<String> response = as(professor, "PROFESSOR");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        List<String> ids = new ArrayList<>();
        List<String> roles = new ArrayList<>();
        body.path("items").forEach(row -> {
            ids.add(row.get("id").asText());
            roles.add(row.get("role").asText());
        });

        assertThat(roles).containsOnly("PROFESSOR", "GESTOR");
        assertThat(ids).contains(professor.toString(), gestor.toString());
        assertThat(ids).doesNotContain(student.toString(), admin.toString());
    }

    @Test
    void an_admin_can_search_and_page_the_directory_and_a_bare_call_is_paged_by_default() throws Exception {
        String email = "m53-directory-" + UUID.randomUUID() + "@utn.edu.ar";
        User searchable = User.createForOrganization(organizationId, "Searchable", "Account", email,
                "$2a$12$h", Role.PROFESSOR, "v1");
        searchable.forceStatusForTest(AccountStatus.ACTIVE);
        searchable.completeOnboarding(true);
        searchable.clearFirstLogin();
        UUID searchableId = repo.saveAndFlush(searchable).getId();

        JsonNode bare = json.readTree(as(admin, "ADMIN").body());
        assertThat(bare.isArray()).isFalse();
        assertThat(bare.path("page").asInt()).isZero();
        assertThat(bare.path("size").asInt()).isEqualTo(20);
        assertThat(bare.path("items").size()).isLessThanOrEqualTo(20);

        String query = email.substring(0, email.indexOf('@'));
        HttpResponse<String> response = as(admin, "ADMIN", "/api/users?q=" + query + "&page=0&size=1");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        JsonNode item = body.path("items").get(0);
        assertThat(body.path("page").asInt()).isZero();
        assertThat(body.path("size").asInt()).isEqualTo(1);
        assertThat(body.path("total_elements").asLong()).isEqualTo(1);
        assertThat(body.path("total_pages").asInt()).isEqualTo(1);
        assertThat(item.path("id").asText()).isEqualTo(searchableId.toString());
        assertThat(item.path("first_names").asText()).isEqualTo("Searchable");
        assertThat(item.path("last_names").asText()).isEqualTo("Account");
        assertThat(item.path("email").asText()).isEqualTo(email);
        assertThat(item.path("role").asText()).isEqualTo("PROFESSOR");
        assertThat(item.path("account_status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void a_bare_call_returns_exactly_the_default_page_and_page_one_returns_the_rest() throws Exception {
        for (int i = 0; i < 26; i++) {
            persistActive(Role.PROFESSOR);
        }
        // 4 seeded accounts + 26 professors: 30 visible to the admin, so 2 pages of 20.
        JsonNode first = json.readTree(as(admin, "ADMIN").body());
        assertThat(first.path("items")).hasSize(20);
        assertThat(first.path("page").asInt()).isZero();
        assertThat(first.path("size").asInt()).isEqualTo(20);
        assertThat(first.path("total_elements").asLong()).isEqualTo(30);
        assertThat(first.path("total_pages").asInt()).isEqualTo(2);

        JsonNode second = json.readTree(as(admin, "ADMIN", "/api/users?page=1").body());
        assertThat(second.path("items")).hasSize(10);
        assertThat(second.path("page").asInt()).isEqualTo(1);
        assertThat(second.path("total_elements").asLong()).isEqualTo(30);
        List<String> ids = new ArrayList<>();
        first.path("items").forEach(r -> ids.add(r.path("id").asText()));
        second.path("items").forEach(r -> ids.add(r.path("id").asText()));
        assertThat(ids).doesNotHaveDuplicates().hasSize(30);
    }

    @Test
    void a_page_size_over_the_maximum_is_rejected() throws Exception {
        HttpResponse<String> response = as(admin, "ADMIN", "/api/users?size=101");

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void a_PROFESSOR_search_keeps_the_existing_staff_role_scope() throws Exception {
        HttpResponse<String> response = as(professor, "PROFESSOR", "/api/users?q=dir-&page=0&size=100");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        List<String> roles = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        body.path("items").forEach(row -> {
            roles.add(row.path("role").asText());
            ids.add(row.path("id").asText());
        });
        assertThat(roles).containsOnly("PROFESSOR", "GESTOR");
        assertThat(ids).contains(professor.toString(), gestor.toString());
        assertThat(ids).doesNotContain(student.toString(), admin.toString());
    }
}

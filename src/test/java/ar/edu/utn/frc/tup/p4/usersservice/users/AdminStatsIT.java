package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP boundary of {@code GET /api/users/admin/stats}. The database is shared across suites and
 * never cleaned, so every count is asserted as a difference between two reads around the seeding.
 * Callers hold the factory pack of their role in the TUP organization, whose totals they read.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminStatsIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository logins;
    @Autowired JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    private UUID persist(Role role, AccountStatus status, boolean deleted) {
        return persistIn(TUP_ID, role, status, deleted);
    }

    private UUID persistIn(UUID organizationId, Role role, AccountStatus status, boolean deleted) {
        String email = "stats-" + UUID.randomUUID() + "@utn.edu.ar";
        User u = organizationId == null ? User.create("First", "Last", email, "$2a$12$h", role, "v1")
                : User.createForOrganization(organizationId, "First", "Last", email, "$2a$12$h", role, "v1");
        u.forceStatusForTest(status);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        if (deleted) {
            u.deactivate();
        }
        return users.saveAndFlush(u).getId();
    }

    private UUID caller(Role role) {
        UUID id = persist(role, AccountStatus.ACTIVE, false);
        initialPacks.forRole(id, role);
        return id;
    }

    private UUID platformCaller() {
        UUID id = persistIn(null, Role.ADMIN, AccountStatus.ACTIVE, false);
        initialPacks.give(id, FactoryPack.PLATFORM_SUPER_ADMIN);
        return id;
    }

    private void loginAt(UUID userId, Instant at) {
        logins.saveAndFlush(LoginHistory.create(userId, at, "10.0.0.1", "Mozilla/5.0", null, null));
    }

    private void confirmedTotp(UUID userId, boolean disabled) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO user_totp (id, user_id, secret_ciphertext, nonce, key_version, status, last_used_step,
                    confirmed_at, disabled_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 'ACTIVE', 0, ?, ?, ?, ?)""",
                UUID.randomUUID().toString(), userId.toString(), new byte[32], new byte[12],
                java.sql.Timestamp.from(now), disabled ? java.sql.Timestamp.from(now) : null,
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
    }

    private HttpResponse<String> get(UUID callerId, Role role, String query) throws IOException, InterruptedException {
        return get(callerId, role, query, TUP_ID);
    }

    private HttpResponse<String> get(UUID callerId, Role role, String query, UUID organizationId)
            throws IOException, InterruptedException {
        return get("/api/users/admin/stats", callerId, role, query, organizationId);
    }

    private HttpResponse<String> get(String path, UUID callerId, Role role, String query, UUID organizationId)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, callerId.toString())
                .header(IdentityHeaders.USER_ROLES, role.name());
        if (organizationId != null) {
            request.header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        }
        return HttpClient.newHttpClient().send(request
                .uri(URI.create("http://localhost:" + port + path + query))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode stats(String query) throws Exception {
        HttpResponse<String> response = get(caller(Role.ADMIN), Role.ADMIN, query);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private JsonNode platformStats() throws Exception {
        HttpResponse<String> response = get(platformCaller(), Role.ADMIN, "", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private long signupsThisWeek(JsonNode body) {
        long sum = 0;
        for (JsonNode bucket : body.get("signups")) {
            sum += bucket.get("count").asLong();
        }
        return sum;
    }

    @Test
    void a_STUDENT_and_a_PROFESSOR_are_denied() throws Exception {
        for (Role role : new Role[] {Role.STUDENT, Role.PROFESSOR}) {
            HttpResponse<String> response = get(caller(role), role, "");

            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(response.headers().firstValue("Content-Type").orElse(""))
                    .startsWith("application/problem+json");
            assertThat(json.readTree(response.body()).get("type").asText()).endsWith("access-denied");
        }
    }

    @Test
    void a_GESTOR_is_allowed() throws Exception {
        UUID gestor = caller(Role.GESTOR);

        assertThat(get(gestor, Role.GESTOR, "").statusCode()).isEqualTo(200);
    }

    @Test
    void an_admin_under_another_organization_or_none_gets_not_found() throws Exception {
        UUID admin = caller(Role.ADMIN);

        assertThat(get(admin, Role.ADMIN, "", UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(get(admin, Role.ADMIN, "", null).statusCode()).isEqualTo(404);
    }

    @Test
    void accounts_of_another_organization_count_only_on_the_platform_totals() throws Exception {
        UUID other = organizations.saveAndFlush(
                Organization.create("stats-" + UUID.randomUUID().toString().substring(0, 8), "Stats other")).getId();
        JsonNode before = stats("");
        JsonNode platformBefore = platformStats();
        persistIn(other, Role.STUDENT, AccountStatus.ACTIVE, false);
        persistIn(other, Role.STUDENT, AccountStatus.ACTIVE, false);
        JsonNode after = stats("");
        JsonNode platformAfter = platformStats();

        assertThat(delta(before, after, "by_role", "STUDENT")).isZero();
        assertThat(delta(platformBefore, platformAfter, "by_role", "STUDENT")).isEqualTo(2);
    }

    @Test
    void the_platform_route_gives_the_platform_totals_to_a_platform_account() throws Exception {
        JsonNode viaAdminRoute = platformStats();
        HttpResponse<String> response = get("/api/users/platform/stats", platformCaller(), Role.ADMIN, "", null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode viaPlatformRoute = json.readTree(response.body());
        assertThat(viaPlatformRoute.at("/users/total").asLong())
                .isGreaterThanOrEqualTo(viaAdminRoute.at("/users/total").asLong());
        assertThat(viaPlatformRoute.has("signups")).isTrue();
    }

    @Test
    void the_platform_route_denies_an_organization_admin_and_a_platform_account_without_the_code() throws Exception {
        UUID admin = caller(Role.ADMIN);
        UUID platformWithoutCode = persistIn(null, Role.ADMIN, AccountStatus.ACTIVE, false);

        assertThat(get("/api/users/platform/stats", admin, Role.ADMIN, "", TUP_ID).statusCode()).isEqualTo(403);
        assertThat(get("/api/users/platform/stats", platformWithoutCode, Role.ADMIN, "", null).statusCode())
                .isEqualTo(403);
    }

    @Test
    void a_platform_account_without_the_platform_code_is_denied() throws Exception {
        UUID platform = persistIn(null, Role.ADMIN, AccountStatus.ACTIVE, false);

        assertThat(get(platform, Role.ADMIN, "", null).statusCode()).isEqualTo(403);
    }

    @Test
    void the_response_has_every_field_in_snake_case_and_no_personal_data() throws Exception {
        String body = get(caller(Role.ADMIN), Role.ADMIN, "").body();
        JsonNode root = json.readTree(body);

        assertThat(root.fieldNames()).toIterable().contains(
                "generated_at", "status", "users", "signups", "active_users", "two_factor_enabled_pct",
                "two_factor_status");
        assertThat(root.get("users").fieldNames()).toIterable().containsExactly("total", "by_role", "by_status");
        assertThat(root.get("users").get("by_role").fieldNames()).toIterable()
                .containsExactly("ADMIN", "GESTOR", "PROFESSOR", "STUDENT");
        assertThat(root.get("users").get("by_status").fieldNames()).toIterable()
                .containsExactly("ACTIVE", "PENDING_ACTIVATION", "DISABLED");
        assertThat(root.get("active_users").fieldNames()).toIterable()
                .containsExactly("last_24h", "last_7d", "last_30d");
        assertThat(Instant.parse(root.get("generated_at").asText())).isNotNull();
        assertThat(body).doesNotContain("@utn.edu.ar");
    }

    @Test
    void users_are_counted_by_role_and_mapped_status_with_disabled_accounts_only_in_status_and_total()
            throws Exception {
        JsonNode before = stats("");
        persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        persist(Role.STUDENT, AccountStatus.PENDING_EMAIL, false);
        persist(Role.STUDENT, AccountStatus.PENDING_COURSE, false);
        persist(Role.PROFESSOR, AccountStatus.ACTIVE, true);
        JsonNode after = stats("");

        // The second read also creates one ACTIVE admin of its own.
        assertThat(delta(before, after, "by_role", "STUDENT")).isEqualTo(3);
        assertThat(delta(before, after, "by_role", "PROFESSOR")).isZero();
        assertThat(delta(before, after, "by_status", "ACTIVE")).isEqualTo(2);
        assertThat(delta(before, after, "by_status", "PENDING_ACTIVATION")).isEqualTo(2);
        long total = after.get("users").get("total").asLong() - before.get("users").get("total").asLong();
        assertThat(total).isEqualTo(delta(before, after, "by_status", "ACTIVE")
                + delta(before, after, "by_status", "PENDING_ACTIVATION")
                + delta(before, after, "by_status", "DISABLED"));
    }

    @Test
    void a_deactivated_account_is_counted_as_disabled() throws Exception {
        JsonNode before = stats("");
        persist(Role.STUDENT, AccountStatus.ACTIVE, true);
        JsonNode after = stats("");

        assertThat(delta(before, after, "by_status", "DISABLED")).isEqualTo(1);
        assertThat(delta(before, after, "by_role", "STUDENT")).isZero();
    }

    private long delta(JsonNode before, JsonNode after, String group, String key) {
        return after.get("users").get(group).get(key).asLong() - before.get("users").get(group).get(key).asLong();
    }

    @Test
    void active_users_are_distinct_users_with_a_login_inside_each_window() throws Exception {
        JsonNode before = stats("");
        Instant now = Instant.now();
        UUID today = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        loginAt(today, now.minus(1, ChronoUnit.HOURS));
        loginAt(today, now.minus(2, ChronoUnit.HOURS));
        UUID thisWeek = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        loginAt(thisWeek, now.minus(3, ChronoUnit.DAYS));
        UUID thisMonth = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        loginAt(thisMonth, now.minus(20, ChronoUnit.DAYS));
        UUID never = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        UUID gone = persist(Role.STUDENT, AccountStatus.ACTIVE, true);
        loginAt(gone, now.minus(1, ChronoUnit.HOURS));
        JsonNode after = stats("");

        assertThat(never).isNotNull();
        assertThat(windowDelta(before, after, "last_24h")).isEqualTo(1);
        assertThat(windowDelta(before, after, "last_7d")).isEqualTo(2);
        assertThat(windowDelta(before, after, "last_30d")).isEqualTo(3);
    }

    private long windowDelta(JsonNode before, JsonNode after, String window) {
        return after.get("active_users").get(window).asLong() - before.get("active_users").get(window).asLong();
    }

    @Test
    void signups_are_grouped_by_iso_week_and_respect_the_range() throws Exception {
        Instant now = Instant.now();
        String from = now.minus(1, ChronoUnit.HOURS).toString();
        String to = now.plus(1, ChronoUnit.DAYS).toString();
        JsonNode before = stats("?from=" + from + "&to=" + to);
        persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        persist(Role.STUDENT, AccountStatus.ACTIVE, true);
        JsonNode after = stats("?from=" + from + "&to=" + to);

        // A live student, a deactivated one (still a signup) and the admin created by the second read.
        assertThat(signupsThisWeek(after) - signupsThisWeek(before)).isEqualTo(3);
        assertThat(after.get("signups").get(0).get("period").asText()).matches("\\d{4}-W\\d{2}");

        String future = now.plus(2, ChronoUnit.DAYS).toString();
        JsonNode empty = stats("?from=" + future + "&to=" + now.plus(3, ChronoUnit.DAYS));
        assertThat(empty.get("signups")).isEmpty();
    }

    @Test
    void two_factor_percentage_counts_only_confirmed_enrolments_that_are_not_disabled() throws Exception {
        UUID withTotp = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        confirmedTotp(withTotp, false);
        UUID disabled = persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        confirmedTotp(disabled, true);
        // The rate is only published from 10 ACTIVE accounts; the shared database may hold fewer.
        for (int i = 0; i < 10; i++) {
            persist(Role.STUDENT, AccountStatus.ACTIVE, false);
        }

        JsonNode body = stats("");
        assertThat(body.get("two_factor_status").isNull()).isTrue();
        long active = body.get("users").get("by_status").get("ACTIVE").asLong();
        long enrolled = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT u.id) FROM users u
                JOIN user_totp t ON t.user_id = u.id AND t.status = 'ACTIVE' AND t.disabled_at IS NULL
                WHERE u.deleted_at IS NULL AND u.account_status = 'ACTIVE' AND u.organization_id = ?""",
                Long.class, TUP_ID.toString());

        assertThat(enrolled).isPositive();
        assertThat(body.get("two_factor_enabled_pct").asDouble())
                .isEqualTo(Math.round(enrolled * 100.0 / active * 10.0) / 10.0);
    }

    @Test
    void a_bad_range_is_a_validation_problem() throws Exception {
        UUID admin = caller(Role.ADMIN);
        String[] queries = {
            "?from=2026-10-10T00:00:00Z&to=2026-10-01T00:00:00Z",
            "?from=not-a-date",
            "?from=2026-10-01T00:00:00-03:00",
            "?unknown=1",
            "?from=2020-01-01T00:00:00Z&to=2026-10-24T00:00:00Z"
        };
        for (String query : queries) {
            HttpResponse<String> response = get(admin, Role.ADMIN, query);

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.headers().firstValue("Content-Type").orElse(""))
                    .startsWith("application/problem+json");
            assertThat(response.body()).contains("/errors/validation");
        }
    }
}

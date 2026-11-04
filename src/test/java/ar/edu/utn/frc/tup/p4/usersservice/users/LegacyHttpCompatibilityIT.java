package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared baseline-compatible assertions: no dependency on new routes or query classes. */
@Transactional
class LegacyHttpCompatibilityIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository entries;
    @Autowired WhitelistRequestRepository requests;
    @Autowired LoginHistoryRepository history;
    @Autowired TokenStore tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired WebApplicationContext context;
    @Autowired EntityManager entityManager;
    @Autowired InitialPackAssignment initialPacks;
    private MockMvc mvc;
    private User admin;
    private String prefix;
    private static final Instant START = Instant.parse("2026-09-01T00:00:00Z");

    @BeforeEach
    void setup() {
        prefix = UUID.randomUUID().toString();
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        jdbc.update("UPDATE email_whitelist SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        admin = user(Role.ADMIN, AccountStatus.ACTIVE, 500);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User user(Role role, AccountStatus accountStatus, int index) {
        User row = User.createForOrganization(TUP_ID, "Legacy", "Person" + index,
                prefix + index + "@example.com", "hash", role, "v1");
        row.forceStatusForTest(accountStatus);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        users.saveAndFlush(row);
        initialPacks.forRole(row.getId(), role);
        jdbc.update("UPDATE users SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(START.plusSeconds(index)),
                row.getId().toString());
        return row;
    }

    private MockHttpServletRequestBuilder query(String route, String parameters, User actor) {
        return get("/api/users" + route + "?" + parameters).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", actor.getRole().name())
                .header("X-Organization-Id", TUP_ID.toString());
    }

    private JsonNode read(String route, String parameters, User actor) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mapper.readTree(mvc.perform(query(route, parameters, actor)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andReturn().getResponse().getContentAsString());
    }

    /** Walks every page (size 100) of the directory and returns all rows in order. */
    private JsonNode readAllPages(User actor) throws Exception {
        var all = mapper.createArrayNode();
        int pages = 1;
        for (int page = 0; page < pages; page++) {
            JsonNode response = read("", "size=100&page=" + page, actor);
            pages = response.get("total_pages").intValue();
            response.get("items").forEach(all::add);
        }
        return all;
    }

    private static List<String> values(JsonNode rows, String field) {
        return StreamSupport.stream(rows.spliterator(), false).map(row -> row.get(field).asText()).toList();
    }

    private static void page(JsonNode result, int page, int size, int total, boolean retention) {
        assertThat(result.isObject()).isTrue();
        List<String> fields = new ArrayList<>();
        result.fieldNames().forEachRemaining(fields::add);
        var expected = new ArrayList<>(List.of("content", "page", "size", "total_elements", "total_pages"));
        if (retention) {
            expected.add("retention_days");
            assertThat(result.get("retention_days").intValue()).isEqualTo(30);
        }
        assertThat(fields).containsExactlyInAnyOrderElementsOf(expected);
        for (String field : expected) {
            assertThat(field.equals("content") ? result.get(field).isArray() : result.get(field).isIntegralNumber()).isTrue();
        }
        assertThat(result.get("page").intValue()).isEqualTo(page);
        assertThat(result.get("size").intValue()).isEqualTo(size);
        assertThat(result.get("total_elements").intValue()).isEqualTo(total);
        assertThat(result.get("total_pages").intValue()).isEqualTo((total + size - 1) / size);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "GESTOR", "PROFESSOR"})
    void directory_pages_are_complete_with_original_visibility_order_and_fields(String role) throws Exception {
        List<String> expected = new ArrayList<>();
        for (int index = 0; index < 105; index++) {
            expected.add(user(Role.PROFESSOR, index % 2 == 0 ? AccountStatus.ACTIVE : AccountStatus.PENDING_EMAIL, index)
                    .getId().toString());
        }
        User student = user(Role.STUDENT, AccountStatus.PENDING_COURSE, 200);
        User deleted = user(Role.PROFESSOR, AccountStatus.ACTIVE, 300);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", deleted.getId().toString());
        User actor = role.equals("ADMIN") ? admin : user(Role.valueOf(role), AccountStatus.ACTIVE, 400);
        expected.add(actor.getId().toString());
        if (role.equals("ADMIN")) {
            expected.add(student.getId().toString());
        }
        JsonNode rows = readAllPages(actor);
        assertThat(rows.size()).isGreaterThan(100);
        assertThat(values(rows, "id")).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(values(rows, "created_at").stream().map(Instant::parse).toList())
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());
        for (JsonNode row : rows) {
            List<String> fields = new ArrayList<>();
            row.fieldNames().forEachRemaining(fields::add);
            // public_ref and avatar_url are additive: the opaque reference a public URL uses instead of the id,
            // and the presigned photo URL (null without a photo or storage).
            assertThat(fields).containsExactlyInAnyOrder("id", "public_ref", "first_names", "last_names", "legajo",
                    "email", "role", "account_status", "created_at", "avatar_url");
            assertThat(row.get("legajo").isNull()).isTrue();
            for (String field : List.of("id", "public_ref", "first_names", "last_names", "email", "role", "account_status", "created_at")) {
                assertThat(row.get(field).isTextual()).isTrue();
            }
        }
        JsonNode filtered = read("", "page=1&size=1&q=absent&status=UNKNOWN&sort=ignored", actor);
        assertThat(filtered.get("items").isArray()).isTrue();
        assertThat(filtered.get("items")).isEmpty();
        assertThat(filtered.get("page").intValue()).isEqualTo(1);
        assertThat(filtered.get("size").intValue()).isEqualTo(1);
        assertThat(filtered.get("total_elements").intValue()).isZero();
        assertThat(filtered.get("total_pages").intValue()).isZero();
    }

    @Test
    void legacy_queue_is_complete_preserves_strings_and_does_not_expire_on_read() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int index = 0; index < 108; index++) {
            var row = WhitelistRequest.createForOrganization(TUP_ID, prefix + index + "@queue.example.com", admin.getId(), "",
                    START.plusSeconds(index), START.plusSeconds(1000));
            if (index == 105) {
                row.approve(admin.getId());
            } else if (index == 106) {
                row.reject(admin.getId(), "declined");
            } else if (index == 107) {
                row.expire(START.plusSeconds(1000));
            }
            requests.saveAndFlush(row);
            jdbc.update("UPDATE whitelist_requests SET created_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(START.plusSeconds(index)), row.getId().toString());
            ids.add(row.getId().toString());
        }
        JsonNode all = read("/whitelist/requests", "", admin);
        assertThat(all.isArray()).isTrue();
        Long organizationRequests = jdbc.queryForObject(
                "SELECT COUNT(*) FROM whitelist_requests WHERE organization_id = ?", Long.class, TUP_ID.toString());
        assertThat(all.size()).isEqualTo(organizationRequests.intValue());
        var fixture = StreamSupport.stream(all.spliterator(), false)
                .filter(row -> row.get("email").asText().startsWith(prefix)).toList();
        assertThat(fixture.stream().map(row -> row.get("id").asText()).toList()).containsExactlyElementsOf(ids.reversed());
        assertThat(fixture.stream().filter(row -> row.get("status").asText().equals("PENDING")).count()).isEqualTo(105);
        for (JsonNode row : fixture) {
            for (String field : List.of("id", "email", "requested_by", "status", "reason", "rejection_reason", "created_at", "expires_at")) {
                assertThat(row.get(field).isTextual()).isTrue();
            }
            assertThat(row.get("reason").asText()).isEmpty();
        }
        assertThat(read("/whitelist/requests", "page=1&size=1&status=APPROVED&email=absent", admin)).isEqualTo(all);
    }

    @Test
    void whitelist_default_blank_and_explicit_pages_keep_flat_metadata_and_nullable_invitation() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int index = 0; index < 25; index++) {
            var row = entries.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID,
                    prefix + index + "@whitelist.example.com", Role.PROFESSOR, admin.getId()));
            jdbc.update("UPDATE email_whitelist SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(START.plusSeconds(index)), row.getId().toString());
            ids.add(row.getId().toString());
        }
        JsonNode first = read("/whitelist", "", admin);
        page(first, 0, 10, 25, false);
        assertThat(values(first.get("content"), "id")).containsExactlyElementsOf(ids.reversed().subList(0, 10));
        assertThat(read("/whitelist", "page=&size=", admin)).isEqualTo(first);
        JsonNode second = read("/whitelist", "page=1&size=8", admin);
        page(second, 1, 8, 25, false);
        assertThat(values(second.get("content"), "id")).containsExactlyElementsOf(ids.reversed().subList(8, 16));
        JsonNode row = first.get("content").get(0);
        List<String> fields = new ArrayList<>();
        row.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "email", "role", "created_at", "invitation");
        assertThat(row.get("invitation").isNull()).isTrue();
    }

    @Test
    void own_history_default_and_explicit_pages_keep_owner_privacy_nulls_and_retention() throws Exception {
        for (int index = 0; index < 25; index++) {
            history.saveAndFlush(LoginHistory.create(admin.getId(), START.plusSeconds(index), "203.0.113.8", null, null, null));
        }
        User other = user(Role.STUDENT, AccountStatus.ACTIVE, 1);
        history.saveAndFlush(LoginHistory.create(other.getId(), START, "203.0.113.9", "other", "AR", "Other"));
        JsonNode first = read("/me/access-history", "", admin);
        page(first, 0, 10, 25, true);
        assertThat(read("/me/access-history", "page=&size=", admin)).isEqualTo(first);
        JsonNode second = read("/me/access-history", "page=1&size=8", admin);
        page(second, 1, 8, 25, true);
        assertThat(second.get("content").get(0).get("logged_in_at").asText()).isEqualTo(START.plusSeconds(16).toString());
        JsonNode row = first.get("content").get(0);
        List<String> fields = new ArrayList<>();
        row.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("logged_in_at", "user_agent", "country", "city");
        for (String field : List.of("user_agent", "country", "city")) {
            assertThat(row.get(field).isNull()).isTrue();
        }
    }

    @Test
    void empty_legacy_pages_are_zero_only() throws Exception {
        for (String route : List.of("/whitelist", "/me/access-history")) {
            page(read(route, "", admin), 0, 10, 0, route.contains("history"));
            mvc.perform(query(route, "page=1", admin)).andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"_=123456", "_=1&_=2&t=one&t=two", "userId=ignored&t=one",
            "page=0&page=1&size=10&size=1", "page=&size=&_=1", "page=0&size=10&t=tracking"})
    void legacy_extras_and_repeated_paging_preserve_the_original_response(String parameters) throws Exception {
        User manager = user(Role.GESTOR, AccountStatus.ACTIVE, 1);
        for (int index = 0; index < 12; index++) {
            entries.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID,
                    prefix + index + "@legacy.example.com", Role.PROFESSOR, admin.getId()));
            history.saveAndFlush(LoginHistory.create(manager.getId(), START.plusSeconds(index), "203.0.113.8", "own", "AR", "City"));
        }
        entries.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID,
                prefix + "@hidden.example.com", Role.ADMIN, admin.getId()));
        history.saveAndFlush(LoginHistory.create(admin.getId(), START, "203.0.113.9", "other", "AR", "Other"));
        for (String route : List.of("/whitelist", "/me/access-history")) {
            JsonNode baseline = read(route, "", manager);
            page(baseline, 0, 10, 12, route.contains("history"));
            assertThat(read(route, parameters, manager)).isEqualTo(baseline);
            assertThat(read(route, "page=1&size=8&_1=a&_1=b", manager)).isEqualTo(read(route, "page=1&size=8", manager));
        }
    }

    /** The whitelist listing filters by role now; the access history still takes it as an ignored extra. */
    @Test
    void role_stays_an_ignored_extra_of_the_access_history() throws Exception {
        User manager = user(Role.GESTOR, AccountStatus.ACTIVE, 1);
        for (int index = 0; index < 12; index++) {
            history.saveAndFlush(LoginHistory.create(manager.getId(), START.plusSeconds(index), "203.0.113.8", "own", "AR", "City"));
        }
        String route = "/me/access-history";
        assertThat(read(route, "role=ADMIN&userId=ignored", manager)).isEqualTo(read(route, "", manager));
    }

    @Test
    void ignored_extras_do_not_bypass_persisted_whitelist_roles_or_deleted_actor_checks() throws Exception {
        User student = user(Role.STUDENT, AccountStatus.ACTIVE, 1);
        mvc.perform(query("/whitelist", "_=1&_=2&role=ADMIN", student)).andExpect(status().isForbidden());
        mvc.perform(query("/whitelist", "_=1", student).header("X-User-Roles", "ADMIN")).andExpect(status().isForbidden());
        User deleted = user(Role.ADMIN, AccountStatus.ACTIVE, 2);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", deleted.getId().toString());
        entityManager.clear();
        mvc.perform(query("/whitelist", "_=1", deleted)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=no", "size=no", "page=2147483647&size=100"})
    void legacy_paging_errors_keep_validation_problem_details(String parameters) throws Exception {
        for (String route : List.of("/whitelist", "/me/access-history")) {
            mvc.perform(query(route, parameters, admin)).andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                    .andExpect(jsonPath("$.status").value(400));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/whitelist", "/whitelist/requests", "/me/access-history", "/auth/sessions"})
    void legacy_unauthenticated_errors_remain_identity_problem_details(String route) throws Exception {
        mvc.perform(get("/api/users" + route)).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401)).andExpect(jsonPath("$.type").isString());
    }

    @Test
    void sessions_remain_complete_last_use_sorted_current_marked_and_read_only() throws Exception {
        List<String> ids = new ArrayList<>();
        try {
            for (int index = 0; index < 25; index++) {
                String sid = UUID.randomUUID().toString();
                ids.add(sid);
                tokens.saveSession(admin.getId(), new TokenStore.SessionData(sid, sid, "Mozilla/5.0", null,
                        null, null, START, START.plusSeconds(index)), Duration.ofMinutes(5));
            }
            var request = query("/auth/sessions", "page=1&size=1", admin).header("X-Session-Id", ids.get(0));
            JsonNode result = mapper.readTree(mvc.perform(request).andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andReturn().getResponse().getContentAsString());
            assertThat(result.isArray()).isTrue();
            assertThat(values(result, "id")).containsExactlyElementsOf(ids.reversed());
            assertThat(StreamSupport.stream(result.spliterator(), false).filter(row -> row.get("current").booleanValue())
                    .map(row -> row.get("id").asText()).toList()).containsExactly(ids.get(0));
            assertThat(tokens.findSessions(admin.getId())).hasSize(25);
        } finally {
            ids.forEach(id -> tokens.deleteSession(admin.getId(), id));
        }
    }
}

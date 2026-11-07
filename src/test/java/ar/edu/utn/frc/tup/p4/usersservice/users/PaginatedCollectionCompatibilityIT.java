package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Compares complete legacy HTTP collections with every opt-in page, not just DTO shapes. */
@Transactional
class PaginatedCollectionCompatibilityIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository entries;
    @Autowired WhitelistRequestRepository requests;
    @Autowired LoginHistoryRepository history;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired WebApplicationContext context;
    @Autowired EntityManager entityManager;
    @Autowired InitialPackAssignment initialPacks;
    private MockMvc mvc;
    private User actor;
    private String prefix;
    private static final Instant START = Instant.parse("2026-09-01T00:00:00Z");

    @BeforeEach
    void setup() {
        prefix = UUID.randomUUID().toString();
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        jdbc.update("UPDATE email_whitelist SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        actor = user(Role.ADMIN, AccountStatus.ACTIVE, 500);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User user(Role role, AccountStatus accountStatus, int index) {
        User row = User.createForOrganization(TUP_ID, "Compatibility", "Person" + index, prefix + index + "@example.com", "hash", role, "v1");
        row.forceStatusForTest(accountStatus);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        users.saveAndFlush(row);
        initialPacks.forRole(row.getId(), role);
        jdbc.update("UPDATE users SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(START.plusSeconds(index)), row.getId().toString());
        return row;
    }

    private JsonNode read(String route, String parameters) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mapper.readTree(mvc.perform(get("/api/users" + route + "?" + parameters)
                        .header("X-Principal-Type", "user").header("X-User-Id", actor.getId().toString())
                        .header("X-User-Roles", actor.getRole().name()).header("X-Organization-Id", TUP_ID.toString()))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andReturn().getResponse().getContentAsString());
    }

    private static List<JsonNode> rows(JsonNode array) {
        List<JsonNode> result = new ArrayList<>();
        array.forEach(result::add);
        return result;
    }

    private List<JsonNode> allPages(String route, String parameters, int size, int total) throws Exception {
        List<JsonNode> result = new ArrayList<>();
        int pages = (total + size - 1) / size;
        for (int page = 0; page < pages; page++) {
            JsonNode response = read(route, parameters + "&size=" + size + "&page=" + page);
            assertThat(response.get("page").intValue()).isEqualTo(page);
            assertThat(response.get("size").intValue()).isEqualTo(size);
            assertThat(response.get("total_elements").intValue()).isEqualTo(total);
            assertThat(response.get("total_pages").intValue()).isEqualTo(pages);
            result.addAll(rows(response.get("content")));
        }
        assertThat(result).hasSize(total).doesNotHaveDuplicates();
        return result;
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "GESTOR", "PROFESSOR"})
    void directory_pages_reconstruct_exact_legacy_population_and_rows_for_each_caller(String role) throws Exception {
        for (int index = 0; index < 105; index++) {
            user(Role.PROFESSOR, index % 2 == 0 ? AccountStatus.ACTIVE : AccountStatus.PENDING_EMAIL, index);
        }
        user(Role.STUDENT, AccountStatus.PENDING_COURSE, 200);
        User deleted = user(Role.PROFESSOR, AccountStatus.ACTIVE, 300);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", deleted.getId().toString());
        if (!role.equals("ADMIN")) {
            actor = user(Role.valueOf(role), AccountStatus.ACTIVE, 400);
        }
        List<JsonNode> legacy = new ArrayList<>();
        for (int page = 0, pages = 1; page < pages; page++) {
            JsonNode response = read("", "size=100&page=" + page);
            pages = response.get("total_pages").intValue();
            legacy.addAll(rows(response.get("items")));
        }
        assertThat(legacy.size()).isGreaterThan(100);
        JsonNode first = read("/paged", "");
        assertThat(first.get("page").intValue()).isZero();
        assertThat(first.get("size").intValue()).isEqualTo(20);
        assertThat(rows(first.get("content"))).containsExactlyElementsOf(legacy.subList(0, 20));
        assertThat(allPages("/paged", "", 20, legacy.size())).containsExactlyElementsOf(legacy);
        assertThat(allPages("/paged", "", 100, legacy.size())).containsExactlyElementsOf(legacy);
    }

    @Test
    void request_pages_reconstruct_full_legacy_queue_and_summary_including_nullable_resolution() throws Exception {
        for (int index = 0; index < 108; index++) {
            var row = WhitelistRequest.createForOrganization(TUP_ID, prefix + index + "@queue.example.com", actor.getId(), "",
                    START.plusSeconds(index), START.plusSeconds(1000));
            if (index == 105) {
                row.approve(actor.getId());
            } else if (index == 106) {
                row.reject(actor.getId(), "declined");
            } else if (index == 107) {
                row.expire(START.plusSeconds(1000));
            }
            requests.saveAndFlush(row);
            jdbc.update("UPDATE whitelist_requests SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(START.plusSeconds(index)), row.getId().toString());
        }
        List<JsonNode> legacy = rows(read("/whitelist/requests", "")).stream()
                .filter(row -> row.get("email").asText().startsWith(prefix)).toList();
        String filter = "email=" + prefix;
        JsonNode first = read("/whitelist/requests/paged", filter);
        assertThat(first.get("page").intValue()).isZero();
        assertThat(first.get("size").intValue()).isEqualTo(20);
        assertThat(rows(first.get("content"))).containsExactlyElementsOf(legacy.subList(0, 20));
        assertThat(allPages("/whitelist/requests/paged", filter, 20, 108)).containsExactlyElementsOf(legacy);
        assertThat(allPages("/whitelist/requests/paged", filter, 100, 108)).containsExactlyElementsOf(legacy);
        JsonNode summary = read("/whitelist/requests/summary", filter);
        assertThat(summary.get("total_elements").intValue()).isEqualTo(108);
        assertThat(summary.get("pending").intValue()).isEqualTo(105);
        for (String state : List.of("approved", "rejected", "expired")) {
            assertThat(summary.get(state).intValue()).isEqualTo(1);
        }
        for (JsonNode row : legacy) {
            assertThat(row.get("resolved_at").isNull()).isEqualTo(List.of("PENDING", "EXPIRED").contains(row.get("status").asText()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/whitelist", "/me/access-history"})
    void enhanced_path_without_effective_filters_preserves_legacy_defaults_and_every_row(String route) throws Exception {
        for (int index = 0; index < 25; index++) {
            if (route.equals("/whitelist")) {
                var row = entries.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID, prefix + index + "@example.com", Role.PROFESSOR, actor.getId()));
                jdbc.update("UPDATE email_whitelist SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(START.plusSeconds(index)), row.getId().toString());
            } else {
                history.saveAndFlush(LoginHistory.create(actor.getId(), START.plusSeconds(index), "203.0.113.8", null, null, null));
            }
        }
        String noFilter = route.equals("/whitelist") ? "email=&sort=createdAt&direction=desc" : "city=&country=";
        assertThat(read(route, noFilter)).isEqualTo(read(route, ""));
        assertThat(allPages(route, noFilter, 8, 25)).containsExactlyElementsOf(allPages(route, "", 8, 25));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/paged", "/whitelist/requests/paged"})
    void new_pages_have_flat_empty_default_and_reject_later_pages(String route) throws Exception {
        String filter = route.equals("/paged") ? "q=" + UUID.randomUUID() : "email=" + UUID.randomUUID();
        JsonNode empty = read(route, filter);
        assertThat(empty.get("content").isArray()).isTrue();
        assertThat(empty.get("content")).isEmpty();
        assertThat(empty.get("page").intValue()).isZero();
        assertThat(empty.get("size").intValue()).isEqualTo(20);
        assertThat(empty.get("total_elements").intValue()).isZero();
        assertThat(empty.get("total_pages").intValue()).isZero();
        mvc.perform(get("/api/users" + route + "?" + filter + "&page=1").header("X-Principal-Type", "user")
                        .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", "ADMIN")
                        .header("X-Organization-Id", TUP_ID.toString()))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/whitelist", "/me/access-history"})
    void unknown_parameters_are_ignored_only_without_new_filter_keys(String route) throws Exception {
        assertThat(read(route, "legacyIgnoredKey=value&legacyIgnoredKey=again")).isEqualTo(read(route, ""));
        String filter = route.equals("/whitelist") ? "email=" : "city=";
        mvc.perform(get("/api/users" + route + "?" + filter + "&legacyIgnoredKey=value").header("X-Principal-Type", "user")
                        .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", "ADMIN")
                        .header("X-Organization-Id", TUP_ID.toString()))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }
}

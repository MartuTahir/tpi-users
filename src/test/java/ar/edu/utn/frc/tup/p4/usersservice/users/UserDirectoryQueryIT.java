package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserCollectionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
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
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Database counts, public projection and existing directory visibility. */
@Transactional
class UserDirectoryQueryIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired UserCollectionService collections;
    @Autowired ActorPermissions actorPermissions;
    @Autowired EntityManager entityManager;
    @Autowired InitialPackAssignment initialPacks;
    private User admin;
    private User manager;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        admin = user("Directory", "Admin", Role.ADMIN, AccountStatus.ACTIVE);
        manager = user("Directory", "Manager", Role.GESTOR, AccountStatus.ACTIVE);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User user(String first, String last, Role role, AccountStatus accountStatus) {
        User row = User.createForOrganization(TUP_ID, first, last, UUID.randomUUID() + "@example.com", "hash", role, "v1");
        row.forceStatusForTest(accountStatus);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        User saved = users.saveAndFlush(row);
        initialPacks.forRole(saved.getId(), role);
        return saved;
    }

    private MockHttpServletRequestBuilder query(User actor, String route, String parameters) {
        return get("/api/users" + route + "?" + parameters).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", actor.getRole().name())
                .header("X-Organization-Id", TUP_ID.toString());
    }

    @Test
    void full_name_accent_whitespace_and_status_filters_use_database_collation() throws Exception {
        user("UniqueÁna", "García", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        user("UniqueÁna", "García", Role.GESTOR, AccountStatus.PENDING_COURSE);
        user("UniqueÁna", "García", Role.STUDENT, AccountStatus.PENDING_EMAIL);
        user("UniqueÁna", "Other", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        mvc.perform(query(manager, "/paged", "size=1&sort=name&direction=asc")
                        .param("q", "  uniqueana\tgarcia  ").param("status", "PENDING_EMAIL,PENDING_COURSE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.total_pages").value(2)).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].password_hash").doesNotExist())
                .andExpect(jsonPath("$.content[0].email").exists());
        mvc.perform(query(admin, "/paged", "status=PENDING_EMAIL&status=PENDING_COURSE").param("q", "uniqueana garcia"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(3));
        mvc.perform(query(manager, "", "")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void name_components_are_not_nullable_and_partial_full_name_search_uses_mysql_collation() throws Exception {
        assertThat(jdbc.queryForList("""
                SELECT IS_NULLABLE FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME IN ('first_names', 'last_names')
                """, String.class)).containsExactly("NO", "NO");
        User row = user("DefensiveÁna", "SurnameFixture", Role.PROFESSOR, AccountStatus.ACTIVE);
        for (String phrase : List.of("defensiveana", "surnamefixture", "ANA surname", row.getEmail())) {
            mvc.perform(query(manager, "/paged", "size=1").param("q", phrase))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(row.getId().toString()));
        }
    }

    @Test
    void empty_status_is_absent_and_duplicate_statuses_do_not_change_visibility_or_counts() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "Pending", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        user(marker, "Active", Role.GESTOR, AccountStatus.ACTIVE);
        user(marker, "Hidden", Role.STUDENT, AccountStatus.ACTIVE);
        for (String selection : List.of("", " \t", "\u00a0\u2003", ", ,", "ACTIVE,,PENDING_EMAIL,ACTIVE,")) {
            mvc.perform(query(manager, "/paged", "size=1").param("q", marker).param("status", selection))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                    .andExpect(jsonPath("$.total_pages").value(2));
        }
        mvc.perform(query(manager, "/paged", "status=ACTIVE&status=ACTIVE&status=ACTIVE&status=ACTIVE&status=ACTIVE").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        mvc.perform(query(manager, "/paged", "size=1&page=1").param("q", marker).param("status", "", "ACTIVE,,PENDING_EMAIL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.content.length()").value(1));
        mvc.perform(query(manager, "/paged", "unexpected=value").param("status", ", ,"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void impossible_extreme_page_executes_only_actor_and_filtered_count() throws Exception {
        entityManager.clear();
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("q", UUID.randomUUID().toString());
        parameters.add("page", "20000000");
        parameters.add("size", "100");
        var statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long authorizationStart = statistics.getPrepareStatementCount();
            actorPermissions.requireSnapshot(admin.getId(), UsersPermissions.USERS_READ);
            long authorizationStatements = statistics.getPrepareStatementCount() - authorizationStart;
            entityManager.clear();
            long before = statistics.getPrepareStatementCount();
            assertThatThrownBy(() -> collections.list(admin.getId(), parameters))
                    .isInstanceOf(ApiException.class).hasMessage("Requested page is out of range.");
            assertThat(statistics.getPrepareStatementCount() - before).isEqualTo(authorizationStatements + 1);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
        mvc.perform(query(admin, "/paged", "page=20000000&size=100"))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void exact_legajo_and_creation_boundaries_exclude_soft_deleted_rows() throws Exception {
        User row = user("DateFixture", "Boundary", Role.PROFESSOR, AccountStatus.ACTIVE);
        jdbc.update("UPDATE users SET legajo = ?, created_at = ? WHERE id = ?", "pager-42", "2026-09-01 00:00:00", row.getId().toString());
        user("DateFixture", "Other", Role.PROFESSOR, AccountStatus.ACTIVE);
        mvc.perform(query(admin, "/paged", "legajo=pager-42&createdFrom=2026-09-01T00:00:00Z&createdTo=2026-09-02T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        mvc.perform(query(admin, "/paged", "legajo=pager")).andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", row.getId().toString());
        mvc.perform(query(admin, "/paged", "legajo=pager-42")).andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
    }

    // Deactivating soft-deletes the row, exactly as UserService.deactivate does.
    private User deactivated(String first, String last, Role role) {
        User row = user(first, last, role, AccountStatus.ACTIVE);
        row.deactivate();
        return users.saveAndFlush(row);
    }

    @Test
    void deactivated_accounts_are_listed_only_when_the_status_filter_asks_for_them() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "Live", Role.PROFESSOR, AccountStatus.ACTIVE);
        user(marker, "Waiting", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        User gone = deactivated(marker, "Gone", Role.PROFESSOR);

        mvc.perform(query(admin, "/paged", "").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "/paged", "status=ACTIVE,PENDING_EMAIL").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "/paged", "status=DEACTIVATED").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.total_pages").value(1))
                .andExpect(jsonPath("$.content[0].id").value(gone.getId().toString()))
                .andExpect(jsonPath("$.content[0].account_status").value("DEACTIVATED"));
        mvc.perform(query(admin, "/paged", "status=ACTIVE&status=DEACTIVATED").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "/paged", "status=DEACTIVATED,ACTIVE,PENDING_EMAIL").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(3));
    }

    @Test
    void deactivated_accounts_page_sort_and_count_with_the_other_filters() throws Exception {
        String marker = UUID.randomUUID().toString();
        deactivated(marker, "Bravo", Role.PROFESSOR);
        deactivated(marker, "Alfa", Role.PROFESSOR);
        deactivated(marker, "Charlie", Role.GESTOR);
        deactivated(marker, "Delta", Role.STUDENT);

        mvc.perform(query(admin, "/paged", "status=DEACTIVATED&size=2&page=1&sort=name&direction=asc").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(4))
                .andExpect(jsonPath("$.total_pages").value(2))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].last_names").value("Charlie"))
                .andExpect(jsonPath("$.content[1].last_names").value("Delta"));
        mvc.perform(query(admin, "/paged", "status=DEACTIVATED&role=PROFESSOR,GESTOR").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(3));
        mvc.perform(query(admin, "/paged", "status=DEACTIVATED&role=STUDENT").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
    }

    @Test
    void a_deleted_row_that_is_not_deactivated_stays_excluded_and_role_visibility_still_applies() throws Exception {
        String marker = UUID.randomUUID().toString();
        User odd = user(marker, "Odd", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", odd.getId().toString());
        deactivated(marker, "Staff", Role.PROFESSOR);
        deactivated(marker, "Pupil", Role.STUDENT);
        deactivated(marker, "Boss", Role.ADMIN);

        mvc.perform(query(admin, "/paged", "status=PENDING_EMAIL").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
        mvc.perform(query(admin, "/paged", "status=DEACTIVATED").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(3));
        // A manager sees only staff accounts, deactivated or not.
        mvc.perform(query(manager, "/paged", "status=DEACTIVATED").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"));
    }

    @Test
    void literal_email_search_and_stable_ties_page_the_entire_dataset() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int index = 0; index < 105; index++) {
            User row = user("LargeDirectory%_!\\", "Same", Role.PROFESSOR, AccountStatus.ACTIVE);
            expected.add(row.getId().toString());
            jdbc.update("UPDATE users SET created_at = ? WHERE id = ?", "2026-09-01 00:00:00", row.getId().toString());
        }
        mvc.perform(query(manager, "/paged", "size=100").param("q", "%_!\\"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(105))
                .andExpect(jsonPath("$.content.length()").value(100));
        mvc.perform(query(manager, "/paged", "size=100&page=1").param("q", "%_!\\"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(5));
        mvc.perform(query(manager, "/paged", "size=100&page=2").param("q", "%_!\\"))
                .andExpect(status().isBadRequest());
        mvc.perform(query(manager, "/paged", "q=" + manager.getEmail()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1)).andExpect(jsonPath("$.size").value(20));
        expected.sort(Comparator.reverseOrder());
        List<String> actual = new ArrayList<>();
        for (int page = 0; page < 2; page++) {
            String json = mvc.perform(query(manager, "/paged", "size=100&page=" + page).param("q", "%_!\\"))
                    .andReturn().getResponse().getContentAsString();
            actual.addAll(com.jayway.jsonpath.JsonPath.read(json, "$.content[*].id"));
        }
        assertThat(actual).containsExactlyElementsOf(expected);
    }

    @Test
    void role_filter_selects_one_or_several_roles_and_ignores_empty_tokens_and_duplicates() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "Professor", Role.PROFESSOR, AccountStatus.ACTIVE);
        user(marker, "Manager", Role.GESTOR, AccountStatus.ACTIVE);
        user(marker, "Student", Role.STUDENT, AccountStatus.ACTIVE);
        for (String selection : List.of("", " 	", ", ,")) {
            mvc.perform(query(admin, "/paged", "size=1").param("q", marker).param("role", selection))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(3));
        }
        mvc.perform(query(admin, "/paged", "role=PROFESSOR").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"));
        mvc.perform(query(admin, "/paged", "role=STUDENT").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        mvc.perform(query(admin, "/paged", "role=PROFESSOR,GESTOR,PROFESSOR,").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "/paged", "role=PROFESSOR&role=GESTOR&role=PROFESSOR").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
    }

    @Test
    void role_filter_combines_with_status_and_search() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "Active", Role.PROFESSOR, AccountStatus.ACTIVE);
        user(marker, "Pending", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        user(marker, "Other", Role.GESTOR, AccountStatus.ACTIVE);
        mvc.perform(query(admin, "/paged", "role=PROFESSOR&status=ACTIVE").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"));
        mvc.perform(query(admin, "/paged", "role=GESTOR&status=PENDING_EMAIL").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
    }

    @Test
    void role_only_narrows_what_the_caller_may_already_see() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "Boss", Role.ADMIN, AccountStatus.ACTIVE);
        user(marker, "Professor", Role.PROFESSOR, AccountStatus.ACTIVE);
        user(marker, "Student", Role.STUDENT, AccountStatus.ACTIVE);
        mvc.perform(query(admin, "/paged", "role=ADMIN").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        for (String hidden : List.of("ADMIN", "STUDENT", "ADMIN,STUDENT")) {
            mvc.perform(query(manager, "/paged", "role=" + hidden).param("q", marker))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0))
                    .andExpect(jsonPath("$.content.length()").value(0));
        }
        mvc.perform(query(manager, "/paged", "role=ADMIN,PROFESSOR,STUDENT").param("q", marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"));
    }

    @Test
    void role_is_validated_only_after_the_caller_is_allowed_to_list() throws Exception {
        User student = user("Directory", "Student", Role.STUDENT, AccountStatus.ACTIVE);
        mvc.perform(query(student, "/paged", "role=bogus")).andExpect(status().isForbidden());
        mvc.perform(query(manager, "/paged", "role=bogus")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
        mvc.perform(query(admin, "/paged", "role=bogus")).andExpect(status().isBadRequest());
    }

    @Test
    void role_and_status_each_have_their_own_category_budget() throws Exception {
        mvc.perform(query(admin, "/paged", "role=" + "ADMIN,".repeat(43))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
        // Each value is under 255 characters, together they are not: the limit is per parameter.
        mvc.perform(query(admin, "/paged", "status=" + "ACTIVE,".repeat(30) + "&role=" + "PROFESSOR,".repeat(24)))
                .andExpect(status().isOk());
    }

    @Test
    void role_sort_uses_the_persisted_role_name_in_both_directions() throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "S", Role.STUDENT, AccountStatus.ACTIVE);
        user(marker, "P", Role.PROFESSOR, AccountStatus.ACTIVE);
        user(marker, "G", Role.GESTOR, AccountStatus.ACTIVE);
        user(marker, "A", Role.ADMIN, AccountStatus.ACTIVE);
        String asc = mvc.perform(query(admin, "/paged", "sort=role&direction=asc").param("q", marker))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String desc = mvc.perform(query(admin, "/paged", "sort=role&direction=desc").param("q", marker))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ascending = com.jayway.jsonpath.JsonPath.read(asc, "$.content[*].role");
        List<String> descending = com.jayway.jsonpath.JsonPath.read(desc, "$.content[*].role");
        assertThat(ascending).containsExactly("ADMIN", "GESTOR", "PROFESSOR", "STUDENT");
        assertThat(descending).containsExactly("STUDENT", "PROFESSOR", "GESTOR", "ADMIN");
    }

    @Test
    void unauthorized_callers_cannot_search_or_count_hidden_users() throws Exception {
        User student = user("Directory", "Student", Role.STUDENT, AccountStatus.ACTIVE);
        mvc.perform(query(student, "/paged", "q=Directory")).andExpect(status().isForbidden());
        mvc.perform(get("/api/users/paged")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users/paged").header("X-Principal-Type", "service").header("X-Service-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/users/paged").header("X-Principal-Type", "user")
                .header("X-User-Id", student.getId().toString()).header("X-User-Roles", "ADMIN")).andExpect(status().isForbidden());
        mvc.perform(get("/api/users/paged").header("X-Principal-Type", "user")
                .header("X-User-Id", UUID.randomUUID().toString()).header("X-User-Roles", "ADMIN"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void email_contains_is_case_insensitive_and_escapes_each_like_metacharacter() throws Exception {
        String marker = UUID.randomUUID().toString();
        User literal = user("Literal", "Email", Role.PROFESSOR, AccountStatus.ACTIVE);
        User decoy = user("Plain", "Email", Role.PROFESSOR, AccountStatus.ACTIVE);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", marker + "%_!@example.com", literal.getId().toString());
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", marker + "plain@example.com", decoy.getId().toString());
        for (String symbol : List.of("%", "_", "!")) {
            mvc.perform(query(admin, "/paged", "size=1").param("q", marker.toUpperCase(java.util.Locale.ROOT) + symbol))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(symbol.equals("%") ? 1 : 0));
        }
        mvc.perform(query(admin, "/paged", "size=1").param("q", marker.toUpperCase(java.util.Locale.ROOT) + "%_!"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(literal.getId().toString()));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 6, 8, 10, 20, 50, 100})
    void all_collections_accept_reviewed_page_sizes(int size) throws Exception {
        mvc.perform(query(admin, "/paged", "size=" + size)).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(size));
        for (String route : new String[]{"/whitelist", "/whitelist/requests/paged", "/me/access-history"}) {
            mvc.perform(query(admin, route, "size=" + size)).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(size));
        }
    }

    @Test
    void oversized_text_is_rejected_and_blank_text_does_not_filter() throws Exception {
        mvc.perform(query(admin, "/paged", "").param("q", "x".repeat(201))).andExpect(status().isBadRequest());
        mvc.perform(query(admin, "/paged", "").param("legajo", "x".repeat(21))).andExpect(status().isBadRequest());
        mvc.perform(query(admin, "/paged", "").param("q", "\u00a0\u2003"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(
                        users.count(ar.edu.utn.frc.tup.p4.usersservice.users.queries.CollectionPredicates.<User>active()
                                .and((root, query, cb) -> cb.equal(root.get("organizationId"), TUP_ID)))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=-1", "size=101", "size=no", "page=no",
            "page=2147483647&size=100", "size=2147483648", "page=0&page=1"})
    void enhanced_collections_reject_invalid_page_bounds(String parameters) throws Exception {
        for (String route : new String[]{"/paged", "/whitelist", "/whitelist/requests/paged", "/me/access-history"}) {
            var request = query(admin, route, parameters);
            if (route.equals("/whitelist")) {
                request.param("email", "");
            } else if (route.equals("/me/access-history")) {
                request.param("city", "");
            }
            mvc.perform(request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"createdAt", "email", "name", "status", "role"})
    void directory_sort_directions_reverse_a_stable_result(String sort) throws Exception {
        String marker = UUID.randomUUID().toString();
        user(marker, "A", Role.PROFESSOR, AccountStatus.PENDING_EMAIL);
        user(marker, "B", Role.GESTOR, AccountStatus.PENDING_COURSE);
        String asc = mvc.perform(query(admin, "/paged", "sort=" + sort + "&direction=asc").param("q", marker))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String desc = mvc.perform(query(admin, "/paged", "sort=" + sort + "&direction=desc").param("q", marker))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ascending = com.jayway.jsonpath.JsonPath.read(asc, "$.content[*].id");
        List<String> descending = com.jayway.jsonpath.JsonPath.read(desc, "$.content[*].id");
        assertThat(ascending).hasSize(2);
        assertThat(descending).containsExactlyElementsOf(ascending.reversed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"role=UNKNOWN", "role=admin", "role=ADMIN,INVALID", "sort=passwordHash", "sort=roles",
            "status=UNKNOWN", "status=ACTIVE,INVALID",
            "status=PENDING", "status=active", "status=,INVALID", "q=a&q=b", "page=-1", "size=0", "size=101",
            "page=2147483647&size=100", "page=oops", "createdFrom=2026-01-01", "direction=sideways", "q=missing&page=1"})
    void invalid_parameters_are_validation_problem_details(String parameters) throws Exception {
        mvc.perform(query(admin, "/paged", parameters)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void invalid_size_is_reported_before_overflow_on_each_strict_collection() throws Exception {
        for (String route : List.of("/paged", "/whitelist", "/whitelist/requests/paged", "/me/access-history")) {
            var request = query(admin, route, "page=5&size=2000000000");
            if (route.equals("/whitelist")) {
                request.param("email", "");
            } else if (route.equals("/me/access-history")) {
                request.param("city", "");
            }
            mvc.perform(request).andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                    .andExpect(jsonPath("$.detail").value("Invalid query parameter: size."));
        }
    }
}

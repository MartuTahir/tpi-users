package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RequestCollectionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.RequestQuery;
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
import org.springframework.web.context.WebApplicationContext;
import org.springframework.util.LinkedMultiValueMap;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Request pages and summary share filtered, persisted database states. */
@Transactional
class RequestCollectionIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired UserRepository users;
    @Autowired WhitelistRequestRepository requests;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired RequestCollectionService collections;
    @Autowired ActorPermissions actorPermissions;
    @Autowired EntityManager entityManager;
    @Autowired InitialPackAssignment initialPacks;
    private User manager;
    private MockMvc mvc;
    private String prefix;
    private static final Instant CREATED = Instant.parse("2026-09-01T00:00:00Z");
    private static final Instant EXPIRES = Instant.parse("2026-09-03T00:00:00Z");

    @BeforeEach
    void setup() {
        manager = actor(Role.GESTOR);
        prefix = UUID.randomUUID().toString();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User actor(Role role) {
        User row = User.createForOrganization(TUP_ID, "Request", "Reader", UUID.randomUUID() + "@example.com", "hash", role, "v1");
        row.forceStatusForTest(AccountStatus.ACTIVE);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        User saved = users.saveAndFlush(row);
        initialPacks.forRole(saved.getId(), role);
        return saved;
    }

    private WhitelistRequest row(String suffix) {
        return requests.saveAndFlush(WhitelistRequest.createForOrganization(TUP_ID, prefix + suffix + "@example.com", manager.getId(),
                "fixture", CREATED, EXPIRES));
    }

    private MockHttpServletRequestBuilder query(User actor, String route, String parameters) {
        return get("/api/users/whitelist/requests" + route + "?" + parameters).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", actor.getRole().name())
                .header("X-Organization-Id", TUP_ID.toString());
    }

    @Test
    void summary_counts_all_filtered_rows_and_never_reclassifies_overdue_pending() throws Exception {
        for (int index = 0; index < 105; index++) {
            row("-" + index);
        }
        WhitelistRequest approved = row("-approved");
        approved.approve(manager.getId());
        WhitelistRequest rejected = row("-rejected");
        rejected.reject(manager.getId(), "fixture rejection");
        row("-expired").expire(EXPIRES);
        requests.flush();
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&size=100"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(108))
                .andExpect(jsonPath("$.total_pages").value(2)).andExpect(jsonPath("$.content.length()").value(100));
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&size=100&page=1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(8));
        mvc.perform(query(manager, "/summary", "email=" + prefix))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(108))
                .andExpect(jsonPath("$.pending").value(105)).andExpect(jsonPath("$.approved").value(1))
                .andExpect(jsonPath("$.rejected").value(1)).andExpect(jsonPath("$.expired").value(1));
        mvc.perform(query(manager, "/summary", "email=" + prefix + "&status=APPROVED&status=REJECTED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.pending").value(0));
        mvc.perform(query(manager, "", "")).andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
    }

    @Test
    void empty_and_duplicate_status_filters_match_page_and_summary_contracts() throws Exception {
        row("-pending");
        row("-approved").approve(manager.getId());
        requests.flush();
        for (String route : new String[]{"/paged", "/summary"}) {
            for (String raw : new String[]{"", " \t", "\u00a0\u2003", ",,", "PENDING,,APPROVED,PENDING"}) {
                mvc.perform(query(manager, route, "email=" + prefix).param("status", raw))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2));
            }
            mvc.perform(query(manager, route, "email=" + prefix + "&status=PENDING&status=PENDING&status=PENDING&status=PENDING&status=PENDING"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
            mvc.perform(query(manager, route, "email=" + prefix).param("status", "PENDING,"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
            mvc.perform(query(manager, route, "email=" + prefix).param("status", " ,PENDING", "", "PENDING"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
            mvc.perform(query(manager, route, "email=" + prefix).param("status", " ".repeat(256)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&size=1&page=1").param("status", "PENDING,,APPROVED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.content.length()").value(1));
        mvc.perform(query(manager, "/summary", "unexpected=value").param("status", ", ,"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void impossible_extreme_page_is_rejected_before_any_content_query() throws Exception {
        row("-pending");
        entityManager.clear();
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("email", prefix);
        parameters.add("page", "20000000");
        parameters.add("size", "100");
        var statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long authorizationStart = statistics.getPrepareStatementCount();
            actorPermissions.requireSnapshot(manager.getId(), UsersPermissions.WHITELIST_REQUESTS_READ);
            long authorizationStatements = statistics.getPrepareStatementCount() - authorizationStart;
            entityManager.clear();
            long before = statistics.getPrepareStatementCount();
            assertThatThrownBy(() -> collections.list(manager.getId(), parameters))
                    .isInstanceOf(ApiException.class).hasMessage("Requested page is out of range.");
            assertThat(statistics.getPrepareStatementCount() - before).isEqualTo(authorizationStatements + 1);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&page=20000000&size=100"))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void direct_service_calls_reject_unknown_deleted_and_unpermissioned_actors() throws Exception {
        User deleted = actor(Role.ADMIN);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", deleted.getId().toString());
        entityManager.clear();
        User unpermissioned = User.createForOrganization(TUP_ID, "Request", "No access",
                UUID.randomUUID() + "@example.com", "hash", Role.STUDENT, "v1");
        unpermissioned.forceStatusForTest(AccountStatus.ACTIVE);
        unpermissioned.completeOnboarding(true);
        unpermissioned.clearFirstLogin();
        unpermissioned = users.saveAndFlush(unpermissioned);
        for (UUID id : new UUID[]{deleted.getId(), UUID.randomUUID(), unpermissioned.getId()}) {
            var parameters = new LinkedMultiValueMap<String, String>();
            assertThatThrownBy(() -> collections.list(id, parameters)).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
            assertThatThrownBy(() -> collections.summary(id, parameters)).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        }
        User student = actor(Role.STUDENT);
        mvc.perform(get("/api/users/whitelist/requests/summary").header("X-Principal-Type", "user")
                .header("X-User-Id", student.getId().toString()).header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden());
    }

    @Test
    void default_request_order_remains_created_at_descending_with_id_ties() throws Exception {
        WhitelistRequest first = row("-first");
        WhitelistRequest second = row("-second");
        jdbc.update("UPDATE whitelist_requests SET created_at = ? WHERE id IN (?, ?)", "2026-09-01 00:00:00",
                first.getId().toString(), second.getId().toString());
        String json = mvc.perform(query(manager, "/paged", "email=" + prefix))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        java.util.List<String> ids = com.jayway.jsonpath.JsonPath.read(json, "$.content[*].id");
        assertThat(ids).containsExactlyElementsOf(java.util.stream.Stream.of(first.getId(), second.getId())
                .map(UUID::toString).sorted(java.util.Comparator.reverseOrder()).toList());
    }

    @Test
    void all_ranges_requester_and_literal_text_are_anded_before_counts() throws Exception {
        WhitelistRequest approved = row("-%_!\\approved");
        approved.approve(manager.getId());
        row("-plain");
        requests.flush();
        jdbc.update("UPDATE whitelist_requests SET created_at = ?, resolved_at = ? WHERE id = ?",
                "2026-09-01 00:00:00", "2026-09-02 00:00:00", approved.getId().toString());
        String filters = "status=APPROVED&requestedBy=" + manager.getId()
                + "&createdFrom=2026-09-01T00:00:00Z&createdTo=2026-09-02T00:00:00Z"
                + "&expiresFrom=2026-09-03T00:00:00Z&expiresTo=2026-09-04T00:00:00Z"
                + "&resolvedFrom=2026-09-02T00:00:00Z&resolvedTo=2026-09-03T00:00:00Z";
        mvc.perform(query(manager, "/paged", filters + "&sort=resolvedAt&direction=asc").param("email", "%_!\\"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].resolved_at").exists());
        mvc.perform(query(manager, "/summary", filters).param("email", "%_!\\"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&createdTo=2026-09-01T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
        mvc.perform(query(manager, "/summary", "email=" + prefix + "&requestedBy=" + UUID.randomUUID()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
    }

    @Test
    void email_search_is_case_and_accent_insensitive_without_treating_literals_as_wildcards() throws Exception {
        WhitelistRequest match = row("-ÁlVarez%_!");
        row("-alvarez-other");
        for (String route : new String[]{"/paged", "/summary"}) {
            mvc.perform(query(manager, route, "").param("email", (prefix + "-alvarez%_!").toUpperCase(java.util.Locale.ROOT)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1));
        }
        mvc.perform(query(manager, "/paged", "").param("email", prefix + "-alvarez%_!"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(match.getId().toString()));
    }

    @Test
    void grouped_summary_executes_one_aggregation_and_matches_filtered_page_totals() throws Exception {
        row("-pending");
        row("-approved").approve(manager.getId());
        row("-rejected").reject(manager.getId(), "fixture");
        row("-expired").expire(EXPIRES);
        requests.flush();
        jdbc.update("UPDATE whitelist_requests SET created_at = ? WHERE requested_email LIKE ?",
                "2026-09-01 00:00:00", prefix + "%");
        entityManager.clear();
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("email", prefix.toUpperCase(java.util.Locale.ROOT));
        parameters.add("status", "APPROVED,REJECTED");
        parameters.add("requestedBy", manager.getId().toString());
        parameters.add("createdFrom", CREATED.toString());
        parameters.add("createdTo", "2026-09-02T00:00:00Z");
        parameters.add("expiresFrom", EXPIRES.toString());
        parameters.add("expiresTo", "2026-09-04T00:00:00Z");
        var statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long authorizationStart = statistics.getPrepareStatementCount();
            actorPermissions.requireSnapshot(manager.getId(), UsersPermissions.WHITELIST_REQUESTS_READ);
            long authorizationStatements = statistics.getPrepareStatementCount() - authorizationStart;
            entityManager.clear();
            long before = statistics.getPrepareStatementCount();
            var summary = collections.summary(manager.getId(), parameters);
            assertThat(statistics.getPrepareStatementCount() - before).isEqualTo(authorizationStatements + 1);
            assertThat(summary.totalElements()).isEqualTo(2);
            assertThat(summary.approved()).isEqualTo(1);
            assertThat(summary.rejected()).isEqualTo(1);
            assertThat(summary.pending()).isZero();
            assertThat(summary.expired()).isZero();
            assertThat(requests.count(RequestQuery.predicate(RequestQuery.input(parameters, false)))).isEqualTo(summary.totalElements());
            parameters.add("size", "1");
            assertThat(collections.list(manager.getId(), parameters).totalElements()).isEqualTo(summary.totalElements());
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
        mvc.perform(query(manager, "/summary", "email=not-present-" + prefix)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total_elements").value(0)).andExpect(jsonPath("$.pending").value(0))
                .andExpect(jsonPath("$.approved").value(0)).andExpect(jsonPath("$.rejected").value(0))
                .andExpect(jsonPath("$.expired").value(0));
    }

    @Test
    void review_permissions_apply_to_pages_and_counts() throws Exception {
        User professor = actor(Role.PROFESSOR);
        for (String route : new String[]{"/paged", "/summary"}) {
            mvc.perform(query(professor, route, "")).andExpect(status().isForbidden());
            mvc.perform(get("/api/users/whitelist/requests" + route)).andExpect(status().isUnauthorized());
            mvc.perform(query(actor(Role.ADMIN), route, "email=missing"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(0));
            mvc.perform(get("/api/users/whitelist/requests" + route).header("X-Principal-Type", "user")
                    .header("X-User-Id", professor.getId().toString()).header("X-User-Roles", "ADMIN"))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"createdAt", "email", "status", "expiresAt", "resolvedAt"})
    void reviewed_sorts_are_deterministic_in_both_directions(String sort) throws Exception {
        WhitelistRequest first = row("-a");
        WhitelistRequest second = row("-b");
        jdbc.update("UPDATE whitelist_requests SET created_at = ? WHERE id IN (?, ?)", "2026-09-01 00:00:00",
                first.getId().toString(), second.getId().toString());
        String asc = mvc.perform(query(manager, "/paged", "email=" + prefix + "&sort=" + sort + "&direction=asc"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String desc = mvc.perform(query(manager, "/paged", "email=" + prefix + "&sort=" + sort + "&direction=DESC"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        java.util.List<String> ascending = com.jayway.jsonpath.JsonPath.read(asc, "$.content[*].id");
        java.util.List<String> descending = com.jayway.jsonpath.JsonPath.read(desc, "$.content[*].id");
        assertThat(descending).containsExactlyElementsOf(ascending.reversed());
        if (!sort.equals("email")) {
            assertThat(ascending).containsExactlyElementsOf(java.util.stream.Stream.of(first.getId(), second.getId())
                    .map(UUID::toString).sorted().toList());
        }
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&size=1&page=2")).andExpect(status().isBadRequest());
    }

    @Test
    void nullable_resolution_sort_and_ranges_do_not_reclassify_pending() throws Exception {
        WhitelistRequest pending = row("-pending");
        WhitelistRequest resolved = row("-resolved");
        resolved.approve(manager.getId());
        requests.flush();
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&sort=resolvedAt&direction=asc"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(pending.getId().toString()))
                .andExpect(jsonPath("$.content[0].resolved_at").isEmpty());
        mvc.perform(query(manager, "/paged", "email=" + prefix + "&sort=resolvedAt&direction=desc"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(resolved.getId().toString()));
        mvc.perform(query(manager, "/summary", "email=" + prefix + "&resolvedFrom=2026-01-01T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(1)).andExpect(jsonPath("$.pending").value(0));
        mvc.perform(query(manager, "/paged", "").param("email", "x".repeat(256))).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=UNKNOWN", "status=PENDING,INVALID", "requestedBy=1-1-1-1-1", "requestedBy=garbage",
            "email=a&email=b", "expiresFrom=2026-01-01", "resolvedFrom=2026-09-02T00:00:00Z&resolvedTo=2026-09-01T00:00:00Z",
            "sort=reason", "sort=requestedBy", "direction=sideways", "size=101", "page=-1", "role=ADMIN"})
    void invalid_page_parameters_are_problem_details(String parameters) throws Exception {
        mvc.perform(query(manager, "/paged", parameters)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=0", "size=20", "sort=email", "direction=asc", "status=UNKNOWN", "requestedBy=garbage"})
    void summary_rejects_unrelated_and_invalid_parameters(String parameters) throws Exception {
        mvc.perform(query(manager, "/summary", parameters)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }
}

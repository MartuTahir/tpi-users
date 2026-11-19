package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real MySQL pagination, including timestamp ties and active-row totals.
 * These read-query assertions do not depend on commit: fixture isolation rolls back
 * so the shared integration database and other tests retain their existing rows.
 */
@Transactional
class WhitelistPaginationIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired WhitelistService service;
    @Autowired EmailWhitelistRepository entries;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired WebApplicationContext context;
    private UUID actor;

    @BeforeEach
    void isolateActiveRows() {
        jdbc.update("UPDATE email_whitelist SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        User manager = User.createForOrganization(TUP_ID, "Test", "Manager",
                "pagination-" + UUID.randomUUID() + "@example.com", "$2a$12$h", Role.GESTOR, "v1");
        manager.forceStatusForTest(AccountStatus.ACTIVE);
        manager.completeOnboarding(true);
        manager.clearFirstLogin();
        actor = users.saveAndFlush(manager).getId();
        packSeeder.seed();
        initialPacks.forRole(actor, Role.GESTOR);
    }

    private String entryAt(Instant createdAt) {
        EmailWhitelist entry = entries.saveAndFlush(
                EmailWhitelist.createForOrganization(TUP_ID,
                        "pagination-" + UUID.randomUUID() + "@example.com", Role.PROFESSOR, actor));
        jdbc.update("UPDATE email_whitelist SET created_at = ? WHERE id = ?",
                Timestamp.from(createdAt), entry.getId().toString());
        entityManager.clear();
        return entry.getId().toString();
    }

    @Test
    void database_pages_have_stable_order_and_exclude_soft_deleted_entries_from_totals() {
        List<String> tiedIds = new ArrayList<>();
        for (int index = 0; index < 22; index++) {
            tiedIds.add(entryAt(Instant.parse("2026-09-01T12:00:00Z")));
        }
        tiedIds.sort(Comparator.reverseOrder());
        List<String> expected = new ArrayList<>();
        expected.add(entryAt(Instant.parse("2026-09-30T12:00:00Z")));
        expected.addAll(tiedIds);
        String removed = entryAt(Instant.parse("2026-10-01T12:00:00Z"));
        service.remove(actor, UUID.fromString(removed));
        entityManager.flush();
        entityManager.clear();

        WhitelistPageResponse first = service.list(actor, 0, 10);
        WhitelistPageResponse second = service.list(actor, 1, 10);
        WhitelistPageResponse last = service.list(actor, 2, 10);
        assertThat(first.content()).extracting(WhitelistEntryResponse::id).containsExactlyElementsOf(expected.subList(0, 10));
        assertThat(second.content()).extracting(WhitelistEntryResponse::id).containsExactlyElementsOf(expected.subList(10, 20));
        assertThat(last.content()).extracting(WhitelistEntryResponse::id).containsExactlyElementsOf(expected.subList(20, 23));
        assertThat(first.page()).isZero();
        assertThat(first.size()).isEqualTo(10);
        assertThat(first.totalElements()).isEqualTo(23);
        assertThat(first.totalPages()).isEqualTo(3);
        assertThat(second.page()).isEqualTo(1);
        assertThat(second.totalElements()).isEqualTo(23);
        assertThat(service.list(actor, 0, 10)).isEqualTo(first);
        assertThat(entries.findById(UUID.fromString(removed))).get()
                .extracting(EmailWhitelist::getDeletedAt).isNotNull();
        assertThatThrownBy(() -> service.list(actor, 3, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void only_page_zero_is_valid_when_the_database_has_no_active_entries() {
        assertThat(service.list(actor, 0, 10)).isEqualTo(new WhitelistPageResponse(List.of(), 0, 10, 0, 0));
        assertThatThrownBy(() -> service.list(actor, 1, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getMessage()).isEqualTo("Requested page is out of range."));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 9, 10, 11, 25, 50, 100})
    void valid_http_sizes_return_database_pages_with_correct_metadata(int size) throws Exception {
        List<String> expected = new ArrayList<>();
        for (int index = 0; index < 12; index++) {
            expected.add(entryAt(Instant.parse("2026-09-01T12:00:00Z").plusSeconds(index)));
        }
        expected = expected.reversed();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var response = mvc.perform(get("/api/users/whitelist").param("page", "0").param("size", Integer.toString(size))
                        .header("X-Principal-Type", "user").header("X-User-Id", actor.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(size))
                .andExpect(jsonPath("$.content.length()").value(Math.min(size, 12)))
                .andExpect(jsonPath("$.total_elements").value(12))
                .andExpect(jsonPath("$.total_pages").value((12 + size - 1) / size));
        for (int index = 0; index < Math.min(size, 12); index++) {
            response.andExpect(jsonPath("$.content[" + index + "].id").value(expected.get(index)));
        }
    }

    @Test
    void omitted_http_parameters_default_to_page_zero_and_size_ten() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/whitelist")
                        .header("X-Principal-Type", "user").header("X-User-Id", actor.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.total_elements").value(0))
                .andExpect(jsonPath("$.total_pages").value(0));
    }

    @Test
    void http_security_preserves_manager_and_admin_access_and_denies_other_roles() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (Role role : List.of(Role.ADMIN, Role.GESTOR, Role.PROFESSOR, Role.STUDENT)) {
            User caller = User.createForOrganization(TUP_ID, "Test", "Caller",
                    "caller-" + UUID.randomUUID() + "@example.com", "$2a$12$h", role, "v1");
            caller.forceStatusForTest(AccountStatus.ACTIVE);
            caller.completeOnboarding(true);
            caller.clearFirstLogin();
            UUID callerId = users.saveAndFlush(caller).getId();
            initialPacks.forRole(callerId, role);
            var result = mvc.perform(get("/api/users/whitelist?page=0&size=10")
                    .header("X-Principal-Type", "user")
                    .header("X-User-Id", callerId.toString()).header("X-Organization-Id", TUP_ID.toString())
                    .header("X-User-Roles", role.name()));
            if (role == Role.ADMIN || role == Role.GESTOR) {
                result.andExpect(status().isOk()).andExpect(jsonPath("$.page").value(0));
            } else {
                result.andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
            }
        }
        mvc.perform(get("/api/users/whitelist?page=0&size=10")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=-1", "size=101", "size=100000", "size=invalid",
            "page=-1", "page=invalid", "page=2147483647", "page=1"})
    void invalid_http_queries_use_validation_problem_details(String query) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/whitelist?" + query)
                        .header("X-Principal-Type", "user").header("X-User-Id", actor.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.stackTrace").doesNotExist());
    }

    @Test
    void pagination_parameters_do_not_exempt_any_account_gate() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User caller = User.createForOrganization(TUP_ID, "Test", "Caller",
                "gated-" + UUID.randomUUID() + "@example.com", "$2a$12$h", Role.GESTOR, "v1");
        caller = users.saveAndFlush(caller);
        UUID callerId = caller.getId();
        mvc.perform(get("/api/users/whitelist?page=0&size=10")
                        .header("X-Principal-Type", "user").header("X-User-Id", callerId.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.PENDING_ACCOUNT.toString()));
        caller.forceStatusForTest(AccountStatus.ACTIVE);
        caller = users.saveAndFlush(caller);
        mvc.perform(get("/api/users/whitelist?page=0&size=10")
                        .header("X-Principal-Type", "user").header("X-User-Id", callerId.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ONBOARDING_PENDING.toString()));
        caller.clearFirstLogin();
        caller.requirePasswordChange();
        users.saveAndFlush(caller);
        mvc.perform(get("/api/users/whitelist?page=0&size=10")
                        .header("X-Principal-Type", "user").header("X-User-Id", callerId.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.PASSWORD_CHANGE_REQUIRED.toString()));
    }

    @Test
    void service_checks_the_persisted_role_even_when_identity_headers_claim_admin() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User caller = User.createForOrganization(TUP_ID, "Test", "Caller",
                "role-" + UUID.randomUUID() + "@example.com", "$2a$12$h", Role.PROFESSOR, "v1");
        caller.forceStatusForTest(AccountStatus.ACTIVE);
        caller.completeOnboarding(true);
        caller.clearFirstLogin();
        UUID callerId = users.saveAndFlush(caller).getId();
        mvc.perform(get("/api/users/whitelist?page=0&size=10")
                        .header("X-Principal-Type", "user").header("X-User-Id", callerId.toString())
                        .header("X-Organization-Id", TUP_ID.toString())
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
    }
}

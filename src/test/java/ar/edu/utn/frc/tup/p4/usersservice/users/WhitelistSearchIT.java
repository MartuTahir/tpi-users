package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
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

import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Entire-dataset literal whitelist search against production MySQL collation. */
@Transactional
class WhitelistSearchIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired EmailWhitelistRepository entries;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired InitialPackAssignment initialPacks;
    private UUID actor;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        jdbc.update("UPDATE email_whitelist SET deleted_at = CURRENT_TIMESTAMP(6) WHERE deleted_at IS NULL");
        User manager = User.createForOrganization(TUP_ID, "Search", "Manager", UUID.randomUUID() + "@example.com", "hash", Role.GESTOR, "v1");
        manager.forceStatusForTest(AccountStatus.ACTIVE);
        manager.completeOnboarding(true);
        manager.clearFirstLogin();
        actor = users.saveAndFlush(manager).getId();
        initialPacks.forRole(actor, Role.GESTOR);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private void entry(String email, Role role, String date) {
        var row = entries.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID, email, role, actor));
        jdbc.update("UPDATE email_whitelist SET created_at = ? WHERE id = ?", date, row.getId().toString());
    }

    private MockHttpServletRequestBuilder query(String query) {
        return get("/api/users/whitelist?" + query).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.toString()).header("X-User-Roles", "GESTOR")
                .header("X-Organization-Id", TUP_ID.toString());
    }

    @Test
    void finds_an_email_beyond_first_hundred_before_counting_and_paging() throws Exception {
        entry("outside-first-100@example.com", Role.PROFESSOR, "2026-01-01 00:00:00");
        for (int index = 0; index < 110; index++) {
            entry("recent-" + index + "@example.com", Role.PROFESSOR, "2026-10-01 00:00:00");
        }
        mvc.perform(query("size=100")).andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(111));
        mvc.perform(query("email=OUTSIDE-first-100&size=8"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].email").value("outside-first-100@example.com"))
                .andExpect(jsonPath("$.total_elements").value(1)).andExpect(jsonPath("$.total_pages").value(1));
    }

    @Test
    void literal_search_dates_sort_and_visibility_are_combined_before_totals() throws Exception {
        entry("a%_!\\special@example.com", Role.PROFESSOR, "2026-09-01 00:00:00");
        entry("z%_!\\special@example.com", Role.PROFESSOR, "2026-09-02 00:00:00");
        entry("not-special@example.com", Role.PROFESSOR, "2026-09-02 00:00:00");
        entry("hidden%_!\\special@example.com", Role.ADMIN, "2026-09-02 00:00:00");
        entry("old%_!\\special@example.com", Role.PROFESSOR, "2026-08-31 00:00:00");
        mvc.perform(query("sort=email&direction=ASC&size=1")
                        .param("email", "  %_!\\special  ")
                        .param("createdFrom", "2026-09-01T00:00:00Z").param("createdTo", "2026-09-03T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.total_pages").value(2))
                .andExpect(jsonPath("$.content[0].email").value("a%_!\\special@example.com"));
        mvc.perform(query("email=not-found")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.total_elements").value(0));
        mvc.perform(query("email=not-found&page=1")).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sort=passwordHash", "direction=sideways", "createdFrom=2026-01-01",
            "createdFrom=2026-10-02T00:00:00Z&createdTo=2026-10-01T00:00:00Z",
            "createdFrom=2026-10-01T00:00:00%2B03:00", "email=&role=WIZARD", "email=a&email=b", "email=&page=0&page=1",
            "email=&size=10&size=10", "email=&size=", "email=&size=101", "email=&page=-1", "email=&_=1&_=2"})
    void rejects_unsafe_or_invalid_filters(String parameters) throws Exception {
        mvc.perform(query(parameters)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"email=", "createdFrom=2026-09-01T00:00:00Z", "createdTo=2026-10-01T00:00:00Z",
            "sort=email", "direction=asc"})
    void every_new_key_opts_into_strict_unknown_key_validation(String filter) throws Exception {
        mvc.perform(query(filter + "&_=123456")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }
}

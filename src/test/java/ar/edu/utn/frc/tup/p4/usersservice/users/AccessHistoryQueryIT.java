package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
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

import java.time.Instant;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Own-history filtering remains private and counts the entire matching dataset. */
@Transactional
class AccessHistoryQueryIT extends AbstractIntegrationTest {
    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository history;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    private User actor;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        actor = user();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User user() {
        User row = User.create("History", "Query", UUID.randomUUID() + "@example.com", "hash", Role.STUDENT, "v1");
        row.forceStatusForTest(AccountStatus.ACTIVE);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        return users.saveAndFlush(row);
    }

    private LoginHistory row(User owner, String time, String country, String city, String agent) {
        return history.saveAndFlush(LoginHistory.create(owner.getId(), Instant.parse(time), "203.0.113.99", agent, country, city));
    }

    private MockHttpServletRequestBuilder query(String parameters) {
        return get("/api/users/me/access-history?" + parameters).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.getId().toString()).header("X-User-Roles", "STUDENT");
    }

    @Test
    void filters_are_combined_before_paging_without_exposing_ip_or_other_users() throws Exception {
        row(actor, "2026-09-01T00:00:00Z", "AR", "Córdoba%_!\\", "first");
        row(actor, "2026-09-02T00:00:00Z", "AR", "Córdoba%_!\\", "newer");
        row(actor, "2026-09-03T00:00:00Z", "AR", "Córdoba%_!\\", "exclusive");
        row(actor, "2026-09-02T00:00:00Z", "UY", "Córdoba%_!\\", "other country");
        row(actor, "2026-09-02T00:00:00Z", null, null, "unknown");
        row(user(), "2026-09-02T00:00:00Z", "AR", "Córdoba%_!\\", "other user");
        LoginHistory deleted = row(actor, "2026-09-02T00:00:00Z", "AR", "Córdoba%_!\\", "deleted");
        jdbc.update("UPDATE login_history SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?", deleted.getId().toString());
        mvc.perform(query("country=ar&size=1&loggedFrom=2026-09-01T00:00:00Z&loggedTo=2026-09-03T00:00:00Z")
                        .param("city", "  cordoba%_!\\  "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.total_pages").value(2)).andExpect(jsonPath("$.content[0].user_agent").value("newer"))
                .andExpect(jsonPath("$.content[0].ip_address").doesNotExist()).andExpect(jsonPath("$.retention_days").value(30));
        mvc.perform(query("")).andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(5))
                .andExpect(jsonPath("$.size").value(10));
    }

    @Test
    void large_filtered_history_and_unknown_locations_have_correct_totals() throws Exception {
        for (int index = 0; index < 105; index++) {
            row(actor, "2026-09-01T00:00:00Z", "AR", "Large%_!\\", "agent-" + index);
        }
        row(actor, "2026-09-01T00:00:00Z", null, null, "unknown");
        mvc.perform(query("country=AR&size=100").param("city", "%_!\\"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total_elements").value(105))
                .andExpect(jsonPath("$.content.length()").value(100));
        mvc.perform(query("country=AR&size=100&page=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(5));
        mvc.perform(query("country=UY")).andExpect(status().isOk()).andExpect(jsonPath("$.total_pages").value(0))
                .andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(query("country=UY&page=1")).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"country=ZZ", "country=ARG", "country=AR&country=UY", "city=a&city=b", "city=&ip=203.0.113.99",
            "country=AR&userId=anything", "city=&sort=loggedInAt", "loggedFrom=2026-09-01", "loggedFrom=2026-09-01T00:00:00-03:00",
            "loggedFrom=2026-09-02T00:00:00Z&loggedTo=2026-09-01T00:00:00Z", "city=&page=0&page=1", "size=101&country=AR",
            "city=&size=10&size=10", "city=&size=", "city=&page=-1", "city=&_=1&_=2"})
    void invalid_filters_return_validation_problem_details(String parameters) throws Exception {
        mvc.perform(query(parameters)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"loggedFrom=2026-09-01T00:00:00Z", "loggedTo=2026-10-01T00:00:00Z", "country=AR", "city="})
    void every_new_key_opts_into_strict_unknown_key_validation(String filter) throws Exception {
        mvc.perform(query(filter + "&t=123456")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }
}

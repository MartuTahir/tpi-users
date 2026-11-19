package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU #4068 - the read path returns the caller's own login history, newest
 * first, against a real MySQL (Testcontainers).
 */
class AccessHistoryReadIT extends AbstractIntegrationTest {

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final String PASSWORD = "validpassword1";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository history;
    @Autowired LoginHistoryService loginHistoryService;
    @Autowired PasswordEncoder encoder;
    @Autowired WebApplicationContext context;

    private User activeUser(String email) {
        return activeUser(email, Role.STUDENT);
    }

    private User activeUser(String email, Role role) {
        User user = User.createForOrganization(TUP_ID, "Ana", "Perez", email,
                encoder.encode(PASSWORD), role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), role);
        return saved;
    }

    @Test
    void getHistory_returns_newest_first_and_paginates() {
        User user = activeUser("read" + SUF);
        Instant now = Instant.now();

        history.save(LoginHistory.create(user.getId(), now.minusSeconds(120), "203.0.113.1",
                "Firefox", "AR", "Cordoba"));
        history.save(LoginHistory.create(user.getId(), now.minusSeconds(60), "203.0.113.2",
                "Chrome", "AR", "Cordoba"));
        history.save(LoginHistory.create(user.getId(), now, "203.0.113.3",
                "Safari", "AR", "Cordoba"));

        AccessHistoryPageResponse first = loginHistoryService.getHistory(user.getId(), 0, 2);

        assertThat(first.content()).hasSize(2);
        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.totalPages()).isEqualTo(2);
        // Newest first: the most recent login (203.0.113.3) leads the page.
        assertThat(first.content().get(0).ipAddress()).isEqualTo("203.0.113.3");
        assertThat(first.content().get(1).ipAddress()).isEqualTo("203.0.113.2");
        assertThat(first.content().get(0).loggedInAt()).isAfter(first.content().get(1).loggedInAt());

        AccessHistoryPageResponse second = loginHistoryService.getHistory(user.getId(), 1, 2);

        assertThat(second.content()).hasSize(1);
        assertThat(second.content().get(0).ipAddress()).isEqualTo("203.0.113.1");
    }

    @Test
    void http_person_reads_their_own_history_over_json() throws Exception {
        User user = activeUser("http" + SUF);
        Instant now = Instant.now();
        history.save(LoginHistory.create(user.getId(), now.minusSeconds(60), "203.0.113.10",
                "Firefox", "AR", "Cordoba"));
        history.save(LoginHistory.create(user.getId(), now, "203.0.113.11",
                "Chrome", "AR", "Cordoba"));

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", user.getId().toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                // #148 - the raw IP never leaves through the caller's own history.
                .andExpect(jsonPath("$.content[0].ip_address").doesNotExist())
                .andExpect(jsonPath("$.content[1].ip_address").doesNotExist())
                .andExpect(jsonPath("$.content[0].logged_in_at").exists())
                .andExpect(jsonPath("$.content[0].user_agent").value("Chrome"))
                .andExpect(jsonPath("$.content[0].country").value("AR"))
                .andExpect(jsonPath("$.content[0].city").value("Cordoba"))
                .andExpect(content().string(not(containsString("203.0.113"))))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.total_elements").value(2))
                .andExpect(jsonPath("$.total_pages").value(1))
                // #131 - the front shows how much history is kept from this, not a fixed text.
                .andExpect(jsonPath("$.retention_days").value(30));
    }

    @Test
    void http_service_principal_is_rejected() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "test-service"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
    }

    @Test
    void http_bad_page_parameter_returns_validation_problem_details() throws Exception {
        User user = activeUser("badpage" + SUF);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/me/access-history")
                        .param("page", "abc")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", user.getId().toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void http_admin_reads_another_users_history() throws Exception {
        User admin = activeUser("admin" + SUF, Role.ADMIN);
        User target = activeUser("target" + SUF);
        Instant now = Instant.now();
        history.save(LoginHistory.create(target.getId(), now, "203.0.113.20",
                "Firefox", "AR", "Cordoba"));

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/{id}/access-history", target.getId())
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", admin.getId().toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].ip_address").value("203.0.113.20"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.total_pages").value(1));
    }

    @Test
    void http_non_admin_is_rejected_when_reading_another_users_history() throws Exception {
        User caller = activeUser("caller" + SUF);
        User target = activeUser("target2" + SUF);

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/{id}/access-history", target.getId())
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", caller.getId().toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
    }

    @Test
    void http_admin_querying_an_unknown_user_returns_404() throws Exception {
        User admin = activeUser("admin-unknown" + SUF, Role.ADMIN);

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/users/{id}/access-history", UUID.randomUUID())
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", admin.getId().toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ROUTE_NOT_FOUND.toString()));
    }
}

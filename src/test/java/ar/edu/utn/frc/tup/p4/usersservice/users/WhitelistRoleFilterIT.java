package ar.edu.utn.frc.tup.p4.usersservice.users;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Role filter of the whitelist listing: it narrows, never widens, and rejects unknown values. */
@Transactional
class WhitelistRoleFilterIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired UserRepository users;
    @Autowired WebApplicationContext context;
    private User admin;
    private User manager;
    private String marker;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        admin = user(Role.ADMIN);
        manager = user(Role.GESTOR);
        marker = UUID.randomUUID().toString().substring(0, 8);
        entry("professor", Role.PROFESSOR);
        entry("manager", Role.GESTOR);
        entry("admin", Role.ADMIN);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User user(Role role) {
        User row = User.createForOrganization(TUP_ID, "Whitelist", role.name(), UUID.randomUUID() + "@example.com",
                "hash", role, "v1");
        row.forceStatusForTest(AccountStatus.ACTIVE);
        row.completeOnboarding(true);
        row.clearFirstLogin();
        User saved = users.saveAndFlush(row);
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), role);
        return saved;
    }

    private void entry(String name, Role role) {
        whitelist.saveAndFlush(EmailWhitelist.createForOrganization(TUP_ID, name + "." + marker + "@example.com", role,
                admin.getId()));
    }

    private MockHttpServletRequestBuilder query(User actor, String parameters) {
        return get("/api/users/whitelist?email=" + marker + "&" + parameters).header("X-Principal-Type", "user")
                .header("X-User-Id", actor.getId().toString())
                .header("X-Organization-Id", TUP_ID.toString()).header("X-User-Roles", actor.getRole().name());
    }

    @Test
    void role_narrows_by_one_or_several_values_and_without_it_nothing_changes() throws Exception {
        mvc.perform(query(admin, "role=PROFESSOR")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"));
        mvc.perform(query(admin, "role=PROFESSOR,GESTOR")).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "role=PROFESSOR&role=ADMIN")).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(admin, "role=")).andExpect(jsonPath("$.total_elements").value(3));
        mvc.perform(query(admin, "page=0")).andExpect(jsonPath("$.total_elements").value(3));
    }

    @Test
    void role_never_widens_what_a_manager_can_see() throws Exception {
        mvc.perform(query(manager, "page=0")).andExpect(jsonPath("$.total_elements").value(2));
        mvc.perform(query(manager, "role=ADMIN")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total_elements").value(0));
        mvc.perform(query(manager, "role=ADMIN,GESTOR")).andExpect(jsonPath("$.total_elements").value(1));
    }

    @Test
    void an_unknown_role_is_a_validation_error() throws Exception {
        mvc.perform(query(admin, "role=WIZARD")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Custom new-route configuration must not change either legacy processing path. */
@Transactional
@TestPropertySource(properties = {"users.pagination.default-size=8", "users.pagination.max-size=12"})
class PaginationConfigurationIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired UserRepository users;
    @Autowired PaginationProperties pagination;
    @Autowired WebApplicationContext context;
    @Autowired InitialPackAssignment initialPacks;
    private User admin;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        admin = User.createForOrganization(TUP_ID, "Configured", "Admin", UUID.randomUUID() + "@example.com", "hash", Role.ADMIN, "v1");
        admin.forceStatusForTest(AccountStatus.ACTIVE);
        admin.completeOnboarding(true);
        admin.clearFirstLogin();
        users.saveAndFlush(admin);
        initialPacks.forRole(admin.getId(), Role.ADMIN);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpServletRequestBuilder query(String route) {
        return get("/api/users" + route).header("X-Principal-Type", "user")
                .header("X-User-Id", admin.getId().toString()).header("X-User-Roles", "ADMIN")
                .header("X-Organization-Id", TUP_ID.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/paged", "/whitelist/requests/paged"})
    void new_routes_use_the_configured_default_and_maximum(String route) throws Exception {
        assertThat(pagination).isEqualTo(new PaginationProperties(8, 12));
        mvc.perform(query(route)).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(8));
        mvc.perform(query(route).param("size", "12")).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(12));
        mvc.perform(query(route).param("size", "13")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/whitelist", "/me/access-history"})
    void filtered_and_unfiltered_legacy_routes_keep_default_ten_and_maximum_one_hundred(String route) throws Exception {
        String filter = route.equals("/whitelist") ? "email" : "city";
        mvc.perform(query(route)).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(10));
        mvc.perform(query(route).param(filter, "")).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(10));
        for (String size : new String[]{"13", "100"}) {
            mvc.perform(query(route).param("size", size)).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(Integer.parseInt(size)));
            mvc.perform(query(route).param("size", size).param(filter, "")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.size").value(Integer.parseInt(size)));
        }
        mvc.perform(query(route).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(query(route).param("size", "101").param(filter, "")).andExpect(status().isBadRequest());
        mvc.perform(query(route).param(filter, UUID.randomUUID().toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.total_elements").value(0)).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(query(route).param(filter, UUID.randomUUID().toString()).param("page", "1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void a_blank_new_filter_still_activates_strict_legacy_parsing_under_custom_configuration() throws Exception {
        mvc.perform(query("/whitelist").param("email", "").param("_", "123")).andExpect(status().isBadRequest());
        mvc.perform(query("/me/access-history").param("city", "").param("_", "123")).andExpect(status().isBadRequest());
        mvc.perform(query("/whitelist").param("_", "123", "456")).andExpect(status().isOk());
        mvc.perform(query("/me/access-history").param("_", "123", "456")).andExpect(status().isOk());
    }
}

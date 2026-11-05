package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotificationPreferenceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NotificationPreferenceControllerIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/users";
    private static final String REQUESTED = "STAFF_ACCESS_REQUESTED";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private NotificationPreferenceRepository preferences;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void authenticatedUsersCanOnlyEditOwnClosedKeys() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        UUID userId = activeUserId();
        mvc.perform(get(BASE + "/me/notification-preferences"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value(ErrorTypes.NOT_AUTHENTICATED.toString()));

        mvc.perform(get(BASE + "/me/notification-preferences")
                        .header("X-Principal-Type", "user").header("X-User-Id", userId)
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences.length()").value(3))
                .andExpect(jsonPath("$.user_id").doesNotExist())
                .andExpect(jsonPath("$.preferences[0].key").value("STAFF_ACCESS_REQUESTED"))
                .andExpect(jsonPath("$.preferences[0].enabled").value(true))
                .andExpect(jsonPath("$.preferences[1].key").value("STAFF_ACCESS_APPROVED"))
                .andExpect(jsonPath("$.preferences[2].key").value("STAFF_ACCESS_REJECTED"));

        mvc.perform(put(BASE + "/me/notification-preferences/" + REQUESTED)
                        .header("X-Principal-Type", "user").header("X-User-Id", userId)
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json").content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences[0].key").value(REQUESTED))
                .andExpect(jsonPath("$.preferences[0].enabled").value(false));
        org.assertj.core.api.Assertions.assertThat(preferences.findAll())
                .filteredOn(preference -> userId.equals(preference.getUserId()))
                .hasSize(1);

        mvc.perform(put(BASE + "/me/notification-preferences/UNKNOWN")
                        .header("X-Principal-Type", "user").header("X-User-Id", userId)
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json").content("{\"enabled\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));

        mvc.perform(get(BASE + "/internal/notification-preferences/" + userId)
                        .header("X-Principal-Type", "user").header("X-User-Id", userId)
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
        mvc.perform(get(BASE + "/internal/notification-preferences/" + userId)
                        .header("X-Principal-Type", "service").header("X-Service-Id", "notifier")
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-Service-Scopes", "MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
        mvc.perform(get(BASE + "/internal/notification-preferences/" + userId)
                        .header("X-Principal-Type", "service").header("X-Service-Id", "notifier")
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-Service-Scopes", "MS,users.notification-preferences.read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(userId.toString()))
                .andExpect(jsonPath("$.preferences.length()").value(3))
                .andExpect(jsonPath("$.preferences[0].key").value(REQUESTED))
                .andExpect(jsonPath("$.preferences[0].enabled").value(false));

        mvc.perform(get(BASE + "/internal/notification-preferences/" + UUID.randomUUID())
                        .header("X-Principal-Type", "service").header("X-Service-Id", "notifier")
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-Service-Scopes", "MS,users.notification-preferences.read"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ROUTE_NOT_FOUND.toString()));
    }

    private UUID activeUserId() {
        User user = User.createForOrganization(TUP_ID, "Preference", "Owner",
                "pref-" + UUID.randomUUID() + "@utn.edu.ar",
                passwordEncoder.encode("strong-password-1"), Role.STUDENT, "terms-v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }
}

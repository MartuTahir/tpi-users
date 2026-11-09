package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AuthPersonalDataPort;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Base of the privacy integration tests: real MySQL and Redis, real HTTP with
 * the gateway headers. The password check, the second factor and the TOTP
 * state are the only doubles: the password is "good", the code "123456".
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(InMemoryPrivacyStore.class)
abstract class AbstractPrivacyIT extends AbstractIntegrationTest {

    /** The password every test caller "knows". */
    protected static final String PASSWORD = "good";

    /** The second-factor code every test caller "has". */
    protected static final String CODE = "123456";

    /** A response: status and parsed body. */
    protected record Resp(int status, JsonNode body) {
        /** @return the problem code of an error response */
        String code() {
            return body.path("code").asText();
        }
    }

    @LocalServerPort protected int port;
    @Autowired protected UserRepository users;
    @Autowired protected OrganizationRepository organizations;
    @Autowired protected FactoryPackSeeder packSeeder;
    @Autowired protected InitialPackAssignment initialPacks;
    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @MockitoBean protected CredentialService credentials;
    @MockitoBean protected EphemeralTokenService ephemeral;
    @MockitoBean protected AuthPersonalDataPort authPort;

    @BeforeEach
    void defaultDoubles() {
        when(credentials.verifyPasswordOf(any(), eq(PASSWORD))).thenReturn(true);
        when(authPort.isTotpActive(any())).thenReturn(true);
    }

    protected Organization organization(String prefix) {
        packSeeder.seed();
        return organizations.saveAndFlush(Organization.create(
                prefix + "-" + UUID.randomUUID().toString().substring(0, 8), prefix));
    }

    protected User person(Organization organization, Role role) {
        User user = User.createForOrganization(organization.getId(), "Privacy", role.name(),
                "privacy-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        return activate(user, role == Role.ADMIN ? FactoryPack.ORG_ADMIN : FactoryPack.forRole(role.name()));
    }

    protected User superAdmin() {
        User user = User.create("Privacy", "Super", "super-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.ADMIN, "v1");
        return activate(user, FactoryPack.PLATFORM_SUPER_ADMIN);
    }

    private User activate(User user, FactoryPack pack) {
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        packSeeder.seed();
        initialPacks.give(saved.getId(), pack);
        return saved;
    }

    protected Map<String, Object> confirmation() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("password", PASSWORD);
        body.put("two_factor_code", CODE);
        return body;
    }

    protected Map<String, Object> withConfirmation(Map<String, Object> body) {
        Map<String, Object> copy = new LinkedHashMap<>(body);
        copy.put("confirmation", confirmation());
        return copy;
    }

    protected Resp call(String method, String path, User caller, Object body) {
        return call(method, path, caller, caller.getOrganizationId(), body);
    }

    protected Resp call(String method, String path, User caller, UUID organizationId, Object body) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                    .header(IdentityHeaders.USER_ID, caller.getId().toString())
                    .header(IdentityHeaders.USER_ROLES, caller.getRole().name())
                    .header(IdentityHeaders.SESSION_ID, "session-" + caller.getId())
                    .header("Content-Type", "application/json");
            if (organizationId != null) {
                request.header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
            }
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            HttpResponse<String> response = HttpClient.newHttpClient().send(request.build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode parsed = response.body().isBlank() ? json.createObjectNode()
                    : json.readTree(response.body());
            return new Resp(response.statusCode(), parsed);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Files a request for oneself and returns the response. */
    protected Resp fileRequest(User person, String type, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        if (reason != null) {
            body.put("reason", reason);
        }
        if ("RECTIFICATION".equals(type) || "UPDATE".equals(type)) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("data_key", "users.identity");
            item.put("field_name", "first_names");
            item.put("new_value", "Corrected");
            body.put("items", java.util.List.of(item));
        }
        return call("POST", "/api/users/me/data-requests", person, withConfirmation(body));
    }
}

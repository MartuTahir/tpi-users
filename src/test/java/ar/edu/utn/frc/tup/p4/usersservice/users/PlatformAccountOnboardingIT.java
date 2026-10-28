package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A platform account has no student onboarding: after the mandatory password
 * change it must reach its delegated permissions, not {@code onboarding-pending}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestOtpSpy.Config.class)
class PlatformAccountOnboardingIT extends AbstractIntegrationTest {

    private static final String NEW_PASSWORD = "Platform-Changed-456!";

    @LocalServerPort
    int port;

    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired FactoryPackSeeder seeder;
    @Autowired TestOtpSpy otpSpy;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void newPlatformAccountReachesItsPermissionsAfterThePasswordChange() throws Exception {
        UUID creator = operatorWith("platform.account.write");
        String email = "onboarding-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> created = call(creator, "POST", "/api/users/platform/accounts",
                "{\"first_names\":\"Grace\",\"last_names\":\"Hopper\",\"email\":\"" + email + "\"}");
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode body = mapper.readTree(created.body());
        UUID id = UUID.fromString(body.path("id").asText());
        String temporaryPassword = body.path("temporary_password").asText();
        grants.saveAndFlush(UserPermissionGrant.of(id, "platform.organization.read",
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));

        JWTClaimsSet first = login(email, temporaryPassword);
        assertThat(first.getBooleanClaim("pwd")).isTrue();
        assertThat(first.getBooleanClaim("onb")).isFalse();
        assertProblem(call(id, "GET", "/api/users/platform/organizations", null),
                403, "password-change-required");

        assertThat(call(id, "POST", "/api/users/auth/password/change",
                mapper.writeValueAsString(Map.of("current_password", temporaryPassword,
                        "new_password", NEW_PASSWORD))).statusCode()).isEqualTo(200);

        JWTClaimsSet second = login(email, NEW_PASSWORD);
        assertThat(second.getStringClaim("est")).isEqualTo("ACTIVE");
        assertThat(second.getBooleanClaim("pwd")).isFalse();
        assertThat(second.getBooleanClaim("onb")).isFalse();
        assertThat(call(id, "GET", "/api/users/platform/organizations", null).statusCode()).isEqualTo(200);
        assertProblem(call(id, "GET", "/api/users/platform/accounts?page=0&size=20", null),
                403, "access-denied");
    }

    private JWTClaimsSet login(String email, String password) throws Exception {
        HttpResponse<String> challenge = send("/api/users/public/platform/login",
                mapper.writeValueAsString(Map.of("email", email, "password", password)));
        assertThat(challenge.statusCode()).isEqualTo(200);
        HttpResponse<String> verified = send("/api/users/public/platform/2fa/verify",
                mapper.writeValueAsString(Map.of("challenge_id",
                        mapper.readTree(challenge.body()).path("challenge_id").asText(),
                        "code", otpSpy.lastCode())));
        assertThat(verified.statusCode()).isEqualTo(200);
        String access = verified.headers().allValues(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith("fu_pat=")).findFirst().orElseThrow()
                .split(";")[0].substring("fu_pat=".length());
        return SignedJWT.parse(access).getJWTClaimsSet();
    }

    private UUID operatorWith(String permission) {
        User user = User.createForOrganization(null, "Platform", "Operator",
                "operator-" + UUID.randomUUID() + "@example.edu", "$2a$12$h", Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        grants.saveAndFlush(UserPermissionGrant.of(saved.getId(), permission,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        return saved.getId();
    }

    private HttpResponse<String> send(String path, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> call(UUID caller, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user").header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, "application/json");
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response, int status, String typeSuffix) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(mapper.readTree(response.body()).path("type").asText()).endsWith(typeSuffix);
    }
}

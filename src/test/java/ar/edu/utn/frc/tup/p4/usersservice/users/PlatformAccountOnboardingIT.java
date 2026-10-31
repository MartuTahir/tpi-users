package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A platform account is invited by mail and registers by itself. It has no student onboarding, so
 * once registered it must reach its delegated permissions, not {@code onboarding-pending}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestOtpSpy.Config.class)
class PlatformAccountOnboardingIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Platform-Chosen-456!";

    @LocalServerPort
    int port;

    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired FactoryPackSeeder seeder;
    @Autowired TestOtpSpy otpSpy;
    @Autowired StaffInvitationTokenService tokens;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired TermsVersionRepository terms;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void invitedPlatformAccountRegistersByItselfAndReachesItsPermissions() throws Exception {
        UUID inviter = operatorWith("platform.account.write");
        String email = "onboarding-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> invited = call(inviter, "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", email)));
        assertThat(invited.statusCode()).isEqualTo(201);
        UUID invitationId = UUID.fromString(mapper.readTree(invited.body()).path("id").asText());
        // The link only travels by mail, so the test takes a fresh one for the same invitation.
        StaffInvitationTokenService.Issued issued = tokens.resendById(invitationId);
        String token = issued.rawToken();

        HttpResponse<String> peek = send("/api/users/public/staff-invitations/peek",
                mapper.writeValueAsString(Map.of("token", token)));
        assertThat(peek.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(peek.body()).path("next_step").asText()).isEqualTo("register");

        assertThat(send("/api/users/public/staff-invitations/register", mapper.writeValueAsString(Map.of(
                "token", token, "first_names", "Grace", "last_names", "Hopper",
                "password", PASSWORD, "password_confirmation", PASSWORD,
                "terms_version", currentTermsVersion()))).statusCode()).isEqualTo(200);
        String code = ephemeral.find("invit:staff:otp:platform:" + issued.invitation().getWhitelistEntryId())
                .orElseThrow();
        assertThat(send("/api/users/public/staff-invitations/verify-otp",
                mapper.writeValueAsString(Map.of("token", token, "code", code))).statusCode()).isEqualTo(200);

        User account = users.findByOrganizationIdAndEmailIn(null, List.of(email)).get(0);
        assertThat(account.getFirstNames()).isEqualTo("Grace");
        assertThat(account.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.mustChangePassword()).isFalse();
        JWTClaimsSet claims = login(email, PASSWORD);
        assertThat(claims.getStringClaim("est")).isEqualTo("ACTIVE");
        assertThat(claims.getBooleanClaim("pwd")).isFalse();
        assertThat(claims.getBooleanClaim("onb")).isFalse();
        assertThat(call(account.getId(), "GET", "/api/users/platform/organizations", null).statusCode())
                .isEqualTo(200);
        // Nothing was picked, so the account got the read-only pack: it can look, not change.
        assertThat(call(account.getId(), "GET", "/api/users/platform/accounts?page=0&size=20", null).statusCode())
                .isEqualTo(200);
        assertProblem(call(account.getId(), "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", "other-" + UUID.randomUUID() + "@example.edu"))),
                403, "access-denied");
    }

    @Test
    void anOperatorWithoutAccessWriteCannotInviteWithPacks() throws Exception {
        UUID inviter = operatorWith("platform.account.write");
        HttpResponse<String> response = call(inviter, "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", "packs-" + UUID.randomUUID() + "@example.edu",
                        "pack_ids", List.of(UUID.randomUUID()))));
        assertProblem(response, 403, "access-denied");
    }

    @Test
    void aPendingInvitationIsListedAndCanBeRevoked() throws Exception {
        UUID inviter = operatorWith("platform.account.write", "platform.account.read");
        String email = "revoke-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> invited = call(inviter, "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", email)));
        String id = mapper.readTree(invited.body()).path("id").asText();

        assertThat(call(inviter, "GET", "/api/users/platform/accounts/invitations", null).body()).contains(email);
        assertThat(call(inviter, "DELETE", "/api/users/platform/accounts/invitations/" + id, null).statusCode())
                .isEqualTo(204);
        assertThat(call(inviter, "GET", "/api/users/platform/accounts/invitations", null).body())
                .doesNotContain(email);
    }

    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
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

    private UUID operatorWith(String... permissions) {
        User user = User.createForOrganization(null, "Platform", "Operator",
                "operator-" + UUID.randomUUID() + "@example.edu", "$2a$12$h", Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        for (String permission : permissions) {
            grants.saveAndFlush(UserPermissionGrant.of(saved.getId(), permission,
                    UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        }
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

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccessVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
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
    @Autowired PermissionPackRepository packs;
    @Autowired UserPackAssignmentRepository assignments;
    @Autowired AccessVersionService versions;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailWhitelistRepository whitelist;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
        clearPlatformDefaults();
    }

    @AfterEach
    void clearPlatformDefaultsAgain() {
        clearPlatformDefaults();
    }

    private void clearPlatformDefaults() {
        jdbc.update("UPDATE permission_packs SET default_for_role = NULL WHERE holder_kind = 'PLATFORM'");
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

    @Test
    void theDefaultPackOfNewPlatformAccountsIsNotAddedToAnInvitedOne() throws Exception {
        markAsDefaultForNewPlatformAccounts(customPlatformPack("default", "platform.account.write"));
        UUID inviter = operatorWith("platform.account.write");
        String email = "default-" + UUID.randomUUID() + "@example.edu";

        assertThat(completeRegistration(invite(inviter, email, List.of())).statusCode()).isEqualTo(200);

        // Nothing was picked: the read-only pack and nothing else, not the configured default.
        assertThat(packIdsOf(email)).containsExactly(viewerPackId());
    }

    @Test
    void anInvitedAccountGetsOnlyThePackThatWasPicked() throws Exception {
        markAsDefaultForNewPlatformAccounts(customPlatformPack("default", "platform.account.write"));
        UUID inviter = operatorWith(inviterPermissions());
        String email = "picked-" + UUID.randomUUID() + "@example.edu";

        assertThat(completeRegistration(invite(inviter, email, List.of(viewerPackId()))).statusCode())
                .isEqualTo(200);

        assertThat(packIdsOf(email)).containsExactly(viewerPackId());
    }

    @Test
    void anInvitedViewerReadsAsAViewerInItsAccessView() throws Exception {
        UUID inviter = operatorWith(inviterPermissions());
        String email = "viewer-" + UUID.randomUUID() + "@example.edu";
        assertThat(completeRegistration(invite(inviter, email, List.of(viewerPackId()))).statusCode())
                .isEqualTo(200);
        UUID account = users.findByOrganizationIdAndEmailIn(null, List.of(email)).get(0).getId();

        HttpResponse<String> access = call(inviter, "GET", "/api/users/platform/accounts/" + account + "/access",
                null);

        assertThat(access.statusCode()).isEqualTo(200);
        JsonNode view = mapper.readTree(access.body());
        assertThat(view.path("account").path("role").asText()).isEqualTo(FactoryPack.PLATFORM_VIEWER.name());
        assertThat(view.path("sources").path("platform.account.read").get(0).path("type").asText())
                .isEqualTo("ROLE_PACK");
        assertThat(call(inviter, "GET", "/api/users/platform/permissions/roles/PLATFORM_VIEWER", null)
                .statusCode()).isEqualTo(200);
    }

    @Test
    void anInviterWhoLostAccessBeforeTheRegistrationCreatesNoAccount() throws Exception {
        UUID inviter = operatorWith(inviterPermissions());
        String email = "lost-" + UUID.randomUUID() + "@example.edu";
        StaffInvitationTokenService.Issued issued = invite(inviter, email, List.of(viewerPackId()));

        grants.delete(grants.findByUserIdAndPermissionCode(inviter, "platform.access.write").orElseThrow());
        versions.advance(List.of(inviter));

        assertProblem(completeRegistration(issued), 409, "invitation-no-longer-valid");
        assertThat(users.findByOrganizationIdAndEmailIn(null, List.of(email))).isEmpty();
    }

    @Test
    void aPackThatWasRemovedBeforeTheRegistrationCreatesNoAccount() throws Exception {
        UUID inviter = operatorWith(inviterPermissions());
        PermissionPack pack = customPlatformPack("gone", "platform.account.read");
        String email = "gone-" + UUID.randomUUID() + "@example.edu";
        StaffInvitationTokenService.Issued issued = invite(inviter, email, List.of(pack.getId()));

        jdbc.update("UPDATE permission_packs SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                pack.getId().toString());

        assertProblem(completeRegistration(issued), 409, "invitation-no-longer-valid");
        assertThat(users.findByOrganizationIdAndEmailIn(null, List.of(email))).isEmpty();
    }

    @Test
    void anExpiredInvitationIsNoLongerListedAsPending() throws Exception {
        UUID inviter = operatorWith("platform.account.write", "platform.account.read");
        String expired = "expired-" + UUID.randomUUID() + "@example.edu";
        String live = "live-" + UUID.randomUUID() + "@example.edu";
        UUID expiredId = invite(inviter, expired, List.of()).invitation().getId();
        invite(inviter, live, List.of());

        // The link lasts days: the test moves its deadline instead of waiting for it.
        jdbc.update("UPDATE staff_invitations SET expires_at = TIMESTAMPADD(MINUTE, -1, CURRENT_TIMESTAMP(6)) "
                + "WHERE id = ?", expiredId.toString());

        String listed = call(inviter, "GET", "/api/users/platform/accounts/invitations", null).body();
        assertThat(listed).contains(live).doesNotContain(expired);
    }

    @Test
    void aRemovedPackIsRefusedWhenInvitingAndNoMailGoesOut() throws Exception {
        UUID inviter = operatorWith(inviterPermissions());
        PermissionPack pack = customPlatformPack("removed", "platform.account.read");
        jdbc.update("UPDATE permission_packs SET deleted_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                pack.getId().toString());
        String email = "removed-" + UUID.randomUUID() + "@example.edu";

        assertProblem(call(inviter, "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", email, "pack_ids", List.of(pack.getId())))),
                404, "route-not-found");
        assertThat(call(inviter, "GET", "/api/users/platform/accounts/invitations", null).body())
                .doesNotContain(email);
    }

    @Test
    void invitingAgainTheSameAddressAfterRevokingWorksAndOnlyTheLastLinkServes() throws Exception {
        UUID inviter = operatorWith("platform.account.write");
        String email = "again-" + UUID.randomUUID() + "@example.edu";
        StaffInvitationTokenService.Issued first = invite(inviter, email, List.of());
        UUID firstId = first.invitation().getId();

        assertThat(call(inviter, "DELETE", "/api/users/platform/accounts/invitations/" + firstId, null)
                .statusCode()).isEqualTo(204);
        // Nobody registered under the address: the entry that only authorized the invitation is gone too.
        assertThat(whitelist.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, email)).isEmpty();
        StaffInvitationTokenService.Issued second = invite(inviter, email, List.of());
        StaffInvitationTokenService.Issued third = invite(inviter, email, List.of());

        assertThat(peek(first.rawToken()).statusCode()).isEqualTo(404);
        assertThat(peek(second.rawToken()).statusCode()).isEqualTo(404);
        assertThat(peek(third.rawToken()).statusCode()).isEqualTo(200);
        assertThat(completeRegistration(third).statusCode()).isEqualTo(200);
    }

    private String[] inviterPermissions() {
        Set<String> held = new HashSet<>(FactoryPack.PLATFORM_VIEWER.permissions());
        held.add("platform.account.write");
        held.add("platform.access.write");
        return held.toArray(new String[0]);
    }

    private PermissionPack customPlatformPack(String prefix, String... codes) {
        String unique = prefix + "-" + UUID.randomUUID();
        return packs.saveAndFlush(PermissionPack.customPlatform(unique, "Pack " + unique, Set.of(codes), null,
                Instant.now()));
    }

    private void markAsDefaultForNewPlatformAccounts(PermissionPack pack) {
        jdbc.update("UPDATE permission_packs SET default_for_role = 'PLATFORM_SUPER_ADMIN' WHERE id = ?",
                pack.getId().toString());
    }

    private UUID viewerPackId() {
        return packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(FactoryPack.PLATFORM_VIEWER.name())
                .orElseThrow().getId();
    }

    private Set<UUID> packIdsOf(String email) {
        UUID id = users.findByOrganizationIdAndEmailIn(null, List.of(email)).get(0).getId();
        Set<UUID> ids = new HashSet<>();
        assignments.findByUserId(id).forEach(assignment -> ids.add(assignment.getPackId()));
        return ids;
    }

    private StaffInvitationTokenService.Issued invite(UUID inviter, String email, List<UUID> packIds)
            throws Exception {
        HttpResponse<String> invited = call(inviter, "POST", "/api/users/platform/accounts/invitations",
                mapper.writeValueAsString(Map.of("email", email, "pack_ids", packIds)));
        assertThat(invited.statusCode()).isEqualTo(201);
        // The link only travels by mail, so the test takes a fresh one for the same invitation.
        return tokens.resendById(UUID.fromString(mapper.readTree(invited.body()).path("id").asText()));
    }

    private HttpResponse<String> peek(String token) throws Exception {
        return send("/api/users/public/staff-invitations/peek", mapper.writeValueAsString(Map.of("token", token)));
    }

    /** Registers and verifies the mailbox code; returns the answer of the verification. */
    private HttpResponse<String> completeRegistration(StaffInvitationTokenService.Issued issued) throws Exception {
        String token = issued.rawToken();
        assertThat(send("/api/users/public/staff-invitations/register", mapper.writeValueAsString(Map.of(
                "token", token, "first_names", "Grace", "last_names", "Hopper",
                "password", PASSWORD, "password_confirmation", PASSWORD,
                "terms_version", currentTermsVersion()))).statusCode()).isEqualTo(200);
        String code = ephemeral.find("invit:staff:otp:platform:" + issued.invitation().getWhitelistEntryId())
                .orElseThrow();
        return send("/api/users/public/staff-invitations/verify-otp",
                mapper.writeValueAsString(Map.of("token", token, "code", code)));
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

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.nimbusds.jwt.SignedJWT;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Organization-scoped login keeps duplicate addresses and challenges isolated. */
@Import(TestOtpSpy.Config.class)
class OrganizationLoginIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";

    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired TermsVersionRepository terms;
    @Autowired PasswordEncoder encoder;
    @Autowired TestOtpSpy otpSpy;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper mapper;

    @Test
    void duplicateEmailAuthenticatesOnlyInsideItsOrganizationAndScopesBothTokens() throws Exception {
        Organization first = organization("login-a");
        Organization second = organization("login-b");
        String email = "same-" + UUID.randomUUID() + "@utn.edu.ar";
        User firstUser = user(first, email);
        user(second, email);

        var challenge = auth.login(email, PASSWORD, first.getId());
        var tokens = auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), first.getId(), ClientContext.NONE);

        assertThat(SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet().getStringClaim("org_id"))
                .isEqualTo(first.getId().toString());
        assertThat(tokens.refreshToken()).matches("[0-9a-f-]{36}");
        var refreshed = auth.refresh(tokens.refreshToken(), first.getId());
        assertThat(SignedJWT.parse(refreshed.accessToken()).getJWTClaimsSet().getStringClaim("org_id"))
                .isEqualTo(first.getId().toString());
        assertThat(SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet().getSubject())
                .isEqualTo(firstUser.getId().toString());
    }

    @Test
    void aChallengeCannotBeVerifiedInAnotherOrganization() {
        Organization first = organization("challenge-a");
        Organization second = organization("challenge-b");
        String email = "challenge-" + UUID.randomUUID() + "@utn.edu.ar";
        user(first, email);
        user(second, email);

        var challenge = auth.login(email, PASSWORD, first.getId());

        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), second.getId(), ClientContext.NONE))
                .isInstanceOf(ApiException.class);
        assertThat(auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), first.getId(), ClientContext.NONE).accessToken())
                .isNotBlank();
    }

    @Test
    void platformTokensDoNotCarryAnOrganizationClaim() throws Exception {
        String email = "platform-" + UUID.randomUUID() + "@utn.edu.ar";
        User platformUser = User.create("Platform", "User", email, encoder.encode(PASSWORD), Role.ADMIN, "v1");
        platformUser.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(platformUser);

        var challenge = auth.login(email, PASSWORD);
        var tokens = auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode());

        assertThat(SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet().getClaim("org_id")).isNull();
        assertThat(tokens.refreshToken()).matches("[0-9a-f-]{36}");
        var refreshed = auth.refresh(tokens.refreshToken(), null);
        assertThat(SignedJWT.parse(refreshed.accessToken()).getJWTClaimsSet().getClaim("org_id")).isNull();
    }

    @Test
    void publicLoginRequiresAnActiveSlugAndScopesSameAddressByIt() throws Exception {
        MockMvc http = mvc();
        Organization first = organization("http-login-a");
        Organization second = organization("http-login-b");
        Organization suspended = organization("http-login-suspended");
        suspended.suspend();
        organizations.saveAndFlush(suspended);
        String email = "http-same-" + UUID.randomUUID() + "@utn.edu.ar";
        User firstUser = user(first, email);
        user(second, email);

        http.perform(get("/api/users/public/organizations/" + first.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(first.getSlug()))
                .andExpect(jsonPath("$.access_methods").isArray())
                .andExpect(jsonPath("$.self_registration").value(false));

        var missingSlug = http.perform(post("/api/users/public/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsString(java.util.Map.of("email", email, "password", PASSWORD))))
                .andReturn().getResponse();
        var unknownSlug = http.perform(post("/api/users/public/auth/login")
                        .contentType(APPLICATION_JSON).content(loginBody(email, "unknown-org")))
                .andReturn().getResponse();
        var suspendedSlug = http.perform(post("/api/users/public/auth/login")
                        .contentType(APPLICATION_JSON).content(loginBody(email, suspended.getSlug())))
                .andReturn().getResponse();
        var otherEmailUnknownSlug = http.perform(post("/api/users/public/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(loginBody("nobody-" + UUID.randomUUID() + "@utn.edu.ar", "unknown-org")))
                .andReturn().getResponse();

        assertThat(missingSlug.getStatus()).isEqualTo(400);
        assertThat(unknownSlug.getStatus()).isEqualTo(404);
        assertThat(suspendedSlug.getStatus()).isEqualTo(404);
        assertThat(mapper.readTree(unknownSlug.getContentAsString()).get("type"))
                .isEqualTo(mapper.readTree(suspendedSlug.getContentAsString()).get("type"));
        assertThat(mapper.readTree(unknownSlug.getContentAsString()).get("type"))
                .isEqualTo(mapper.readTree(otherEmailUnknownSlug.getContentAsString()).get("type"));

        String challengeJson = http.perform(post("/api/users/public/auth/login")
                        .contentType(APPLICATION_JSON).content(loginBody(email, first.getSlug())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String challengeId = mapper.readTree(challengeJson).get("challenge_id").asText();
        var verified = http.perform(post("/api/users/public/auth/2fa/verify")
                        .contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsString(java.util.Map.of("challenge_id", challengeId,
                                "code", otpSpy.lastCode(), "organization_slug", first.getSlug()))))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        String accessToken = verified.getCookie("fu_at").getValue();
        assertThat(SignedJWT.parse(accessToken).getJWTClaimsSet().getSubject()).isEqualTo(firstUser.getId().toString());
        assertThat(SignedJWT.parse(accessToken).getJWTClaimsSet().getStringClaim("org_id"))
                .isEqualTo(first.getId().toString());
        http.perform(get("/api/users/me")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", firstUser.getId())
                .header("X-Organization-Id", first.getId().toString())
                .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization_id").value(first.getId().toString()))
                .andExpect(jsonPath("$.organization_slug").value(first.getSlug()));
        var capabilities = http.perform(get("/api/users/me/capabilities")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", firstUser.getId())
                .header("X-Organization-Id", first.getId().toString())
                .header("X-User-Roles", "STUDENT"))
                .andReturn().getResponse();
        assertThat(capabilities.getStatus()).withFailMessage(capabilities.getContentAsString()).isEqualTo(200);
        assertThat(mapper.readTree(capabilities.getContentAsString()).path("organization_id").asText())
                .isEqualTo(first.getId().toString());
        assertThat(mapper.readTree(capabilities.getContentAsString()).path("organization_slug").asText())
                .isEqualTo(first.getSlug());
    }

    private Organization organization(String prefix) {
        return organizations.saveAndFlush(Organization.create(
                prefix + "-" + UUID.randomUUID().toString().substring(0, 8), prefix));
    }

    private User user(Organization organization, String email) {
        User user = User.createForOrganization(organization.getId(), "Org", "User", email,
                encoder.encode(PASSWORD), Role.STUDENT, currentTermsVersion());
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private String loginBody(String email, String slug) throws Exception {
        return mapper.writeValueAsString(java.util.Map.of("email", email, "password", PASSWORD,
                "organization_slug", slug));
    }

    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
}

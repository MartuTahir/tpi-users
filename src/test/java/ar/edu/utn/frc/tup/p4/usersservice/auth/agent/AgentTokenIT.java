package ar.edu.utn.frc.tup.p4.usersservice.auth.agent;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AgentPersonalAccessTokenRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLifecycleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Agent tokens end to end: real MySQL schema, real Redis, real signing key, gateway headers in. */
class AgentTokenIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/users/auth/agent-tokens";
    private static final String EXCHANGE = "/api/users/public/auth/agent-tokens/exchange";
    private static final String PASSWORD = "validpassword1";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired PasswordEncoder encoder;
    @Autowired AgentPersonalAccessTokenRepository tokens;
    @Autowired StringRedisTemplate redis;
    @Autowired PasswordService passwords;
    @Autowired OrganizationLifecycleService lifecycle;

    private MockMvc mvc;
    private Organization organization;
    private User professor;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        organization = newOrganization();
        professor = newUser(organization, Role.PROFESSOR);
    }

    private Organization newOrganization() {
        String slug = "agent-" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.saveAndFlush(Organization.create(slug, "Agent " + slug));
    }

    private User newUser(Organization org, Role role) {
        User user = User.createForOrganization(org == null ? null : org.getId(), "Ana", "Perez",
                "ag" + UUID.randomUUID() + "@utn.edu.ar", encoder.encode(PASSWORD), role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, User user) {
        MockHttpServletRequestBuilder withIdentity = builder.header("X-Principal-Type", "user")
                .header("X-User-Id", user.getId().toString())
                .header("X-User-Roles", user.getRole().name())
                .header("X-Session-Id", "session-" + user.getId());
        return user.getOrganizationId() == null ? withIdentity
                : withIdentity.header("X-Organization-Id", user.getOrganizationId().toString());
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String createBody(String scopes) {
        return "{\"name\":\"Laptop\",\"client_id\":\"claude-code\",\"scopes\":" + scopes
                + ",\"current_password\":\"" + PASSWORD + "\"}";
    }

    private JsonNode create(User user) throws Exception {
        String body = mvc.perform(json(as(post(BASE), user), createBody("[\"agent.read\",\"agent.draft\"]")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private JsonNode exchange(String secret) throws Exception {
        String body = mvc.perform(json(post(EXCHANGE), "{\"pat\":\"" + secret + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private void exchangeIsRefused(String secret) throws Exception {
        mvc.perform(json(post(EXCHANGE), "{\"pat\":\"" + secret + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/agent-token-invalid"));
    }

    @Test
    void theFullLifecycleCreateExchangeRevoke() throws Exception {
        JsonNode created = create(professor);
        String secret = created.get("token").asText();
        UUID patId = UUID.fromString(created.get("id").asText());
        assertThat(secret).startsWith("tpi_agent_").hasSize(53);

        AgentPersonalAccessToken stored = tokens.findById(patId).orElseThrow();
        assertThat(stored.getTokenHash()).isEqualTo(TokenHashing.sha256Base64Url(secret));
        assertThat(stored.getTokenHash()).doesNotContain(secret);
        assertThat(stored.getOrganizationId()).isEqualTo(organization.getId());
        assertThat(redis.hasKey("agent:" + patId)).isFalse();

        JsonNode exchanged = exchange(secret);
        JWTClaimsSet claims = SignedJWT.parse(exchanged.get("access_token").asText()).getJWTClaimsSet();
        assertThat(claims.getClaim("type")).isEqualTo("agent");
        assertThat(claims.getSubject()).isEqualTo(professor.getId().toString());
        // Parsing normalizes aud into a list; the wire form is the single string the gateway requires.
        assertThat(SignedJWT.parse(exchanged.get("access_token").asText()).getPayload().toJSONObject().get("aud"))
                .isEqualTo("api-gateway");
        assertThat(claims.getStringClaim("org_id")).isEqualTo(organization.getId().toString());
        assertThat(claims.getStringClaim("pat_id")).isEqualTo(patId.toString());
        assertThat(claims.getStringClaim("client_id")).isEqualTo("claude-code");
        assertThat(claims.getStringClaim("scope")).isEqualTo("agent.draft agent.read");
        assertThat(claims.getStringListClaim("roles")).containsExactly("PROFESSOR");
        assertThat(claims.getClaim("sid")).isNull();
        assertThat(claims.getExpirationTime().getTime() - claims.getIssueTime().getTime()).isEqualTo(600_000L);

        assertThat(redis.hasKey("agent:" + patId)).isTrue();
        Long ttl = redis.getExpire("agent:" + patId);
        assertThat(ttl).isBetween(1L, 600L);
        assertThat(redis.opsForValue().get("agent:" + patId))
                .isEqualTo(Long.toString(claims.getExpirationTime().getTime() / 1000));
        assertThat(tokens.findById(patId).orElseThrow().getLastUsedAt()).isNotNull();

        mvc.perform(as(get(BASE), professor))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].id").value(patId.toString()))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].token_hint").value(secret.substring(49)))
                .andExpect(jsonPath("$[0].token").doesNotExist());

        mvc.perform(as(delete(BASE + "/" + patId), professor)).andExpect(status().isNoContent());
        assertThat(redis.hasKey("agent:" + patId)).isFalse();
        exchangeIsRefused(secret);
        mvc.perform(as(get(BASE), professor)).andExpect(jsonPath("$[0].status").value("REVOKED"));
        mvc.perform(as(delete(BASE + "/" + patId), professor)).andExpect(status().isNoContent());
    }

    @Test
    void nobodyElseCanListOrRevokeAToken() throws Exception {
        UUID patId = UUID.fromString(create(professor).get("id").asText());
        User colleague = newUser(organization, Role.PROFESSOR);

        mvc.perform(as(get(BASE), colleague)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(as(delete(BASE + "/" + patId), colleague)).andExpect(status().isNotFound());
        assertThat(tokens.findById(patId).orElseThrow().getRevokedAt()).isNull();
    }

    @Test
    void aWrongPasswordIsA400AndCreatesNothing() throws Exception {
        mvc.perform(json(as(post(BASE), professor), "{\"name\":\"x\",\"client_id\":\"codex\","
                        + "\"scopes\":[\"agent.read\"],\"current_password\":\"wrong-password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/invalid-password"));
        assertThat(tokens.findByOrganizationIdAndProfessorIdOrderByCreatedAtDesc(organization.getId(),
                professor.getId())).isEmpty();
    }

    @Test
    void onlyAProfessorOfAnOrganizationMayHoldTokens() throws Exception {
        for (Role role : List.of(Role.STUDENT, Role.GESTOR, Role.ADMIN)) {
            mvc.perform(json(as(post(BASE), newUser(organization, role)), createBody("[\"agent.read\"]")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/agent-account-ineligible"));
        }
        User platformProfessor = newUser(null, Role.PROFESSOR);
        mvc.perform(json(as(post(BASE), platformProfessor), createBody("[\"agent.read\"]")))
                .andExpect(status().isForbidden());
    }

    @Test
    void theRubricWriteScopeIsRefusedByDefault() throws Exception {
        mvc.perform(json(as(post(BASE), professor), createBody("[\"agent.rubric.write\"]")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/validation"));
    }

    @Test
    void aCallerWithoutASessionCannotManageTokens() throws Exception {
        mvc.perform(json(post(BASE).header("X-Principal-Type", "user")
                        .header("X-User-Id", professor.getId().toString())
                        .header("X-User-Roles", "PROFESSOR")
                        .header("X-Organization-Id", organization.getId().toString()),
                        createBody("[\"agent.read\"]")))
                .andExpect(status().isForbidden());
    }

    @Test
    void anUnknownOrMalformedSecretIsRefusedWithTheSameAnswer() throws Exception {
        exchangeIsRefused("tpi_agent_" + "Q".repeat(43));
        exchangeIsRefused("garbage");
    }

    @Test
    void changingThePasswordRevokesTheTokensAndTheirMarkers() throws Exception {
        JsonNode created = create(professor);
        String secret = created.get("token").asText();
        UUID patId = UUID.fromString(created.get("id").asText());
        exchange(secret);
        assertThat(redis.hasKey("agent:" + patId)).isTrue();

        passwords.change(professor.getId(), PASSWORD, "a-different-Passw0rd-9");

        AgentPersonalAccessToken stored = tokens.findById(patId).orElseThrow();
        assertThat(stored.getRevokedAt()).isNotNull();
        assertThat(stored.getRevokeReason()).isEqualTo("PASSWORD_CHANGED");
        assertThat(stored.getRevokedBy()).isNull();
        assertThat(redis.hasKey("agent:" + patId)).isFalse();
        exchangeIsRefused(secret);
    }

    @Test
    void suspendingTheOrganizationRevokesItsTokensAndBlocksTheExchange() throws Exception {
        JsonNode created = create(professor);
        String secret = created.get("token").asText();
        UUID patId = UUID.fromString(created.get("id").asText());
        exchange(secret);

        lifecycle.suspend(organization.getId());

        AgentPersonalAccessToken stored = tokens.findById(patId).orElseThrow();
        assertThat(stored.getRevokeReason()).isEqualTo("ORGANIZATION_SUSPENDED");
        assertThat(redis.hasKey("agent:" + patId)).isFalse();
        exchangeIsRefused(secret);
    }

    @Test
    void anExpiredTokenCannotBeExchanged() throws Exception {
        JsonNode created = create(professor);
        String secret = created.get("token").asText();
        UUID patId = UUID.fromString(created.get("id").asText());
        // Backdating through SQL keeps the entity immutable in production code.
        organizationsJdbc().update("update agent_personal_access_tokens set expires_at = ? where id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(5)), patId.toString());

        exchangeIsRefused(secret);
        assertThat(redis.hasKey("agent:" + patId)).isFalse();
    }

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenService agentTokens;

    private String seedToken(String secret) {
        tokens.saveAndFlush(AgentPersonalAccessToken.create(professor.getId(), organization.getId(), "codex", "Seeded",
                TokenHashing.sha256Base64Url(secret), secret.substring(secret.length() - 4),
                new java.util.TreeSet<>(java.util.Set.of("agent.read")), java.time.Instant.now(),
                java.time.Instant.now().plus(java.time.Duration.ofDays(1))));
        return secret;
    }

    private static String randomSecret() {
        return "tpi_agent_" + UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "").substring(0, 11);
    }

    @Test
    void exchangeRacingARevocationNeverLeavesALiveMarkerForARevokedToken() throws Exception {
        for (int round = 0; round < 40; round++) {
            String secret = seedToken(randomSecret());
            UUID patId = tokens.findByTokenHash(TokenHashing.sha256Base64Url(secret)).orElseThrow().getId();
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var exchanging = pool.submit(() -> {
                start.await();
                return mvc.perform(json(post(EXCHANGE), "{\"pat\":\"" + secret + "\"}")).andReturn()
                        .getResponse().getStatus();
            });
            var revoking = pool.submit(() -> {
                start.await();
                agentTokens.revoke(professor.getId(), patId);
                return 0;
            });
            start.countDown();
            int exchangeStatus = exchanging.get();
            revoking.get();
            pool.shutdown();

            assertThat(exchangeStatus).isIn(200, 401);
            assertThat(tokens.findById(patId).orElseThrow().getRevokedAt()).isNotNull();
            assertThat(redis.hasKey("agent:" + patId)).as("round %d", round).isFalse();
            exchangeIsRefused(secret);
        }
    }

    @Test
    void theSixthExchangeInAMinuteOfTheSameTokenIs429WithRetryAfterAndOthersAreUnaffected() throws Exception {
        String burst = seedToken(randomSecret());
        String other = seedToken(randomSecret());
        for (int attempt = 0; attempt < 5; attempt++) {
            exchange(burst);
        }

        mvc.perform(json(post(EXCHANGE), "{\"pat\":\"" + burst + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/too-many-attempts"));

        exchange(other);
    }

    @Test
    void unknownSecretsAreNeverRateLimitedPerToken() throws Exception {
        for (int attempt = 0; attempt < 12; attempt++) {
            exchangeIsRefused(randomSecret());
        }
        exchangeIsRefused("tpi_agent_" + "Y".repeat(43));
        exchangeIsRefused("tpi_agent_" + "Y".repeat(43));
    }

    @Test
    void theListReturnsTheNameOfTheToken() throws Exception {
        create(professor);

        mvc.perform(as(get(BASE), professor)).andExpect(jsonPath("$[0].name").value("Laptop"));
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private org.springframework.jdbc.core.JdbcTemplate organizationsJdbc() {
        return jdbc;
    }
}

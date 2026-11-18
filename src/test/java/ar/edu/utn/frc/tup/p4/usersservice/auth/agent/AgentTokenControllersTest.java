package ar.edu.utn.frc.tup.p4.usersservice.auth.agent;

import ar.edu.utn.frc.tup.p4.usersservice.auth.controllers.AgentTokenController;
import ar.edu.utn.frc.tup.p4.usersservice.auth.controllers.AgentTokenExchangeController;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenExchangeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP contract of the agent token endpoints: status, snake_case bodies, no-store, problem types. */
class AgentTokenControllersTest {

    private static final UUID USER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");
    private static final String SECRET = "tpi_agent_" + "A".repeat(43);

    private static final String CREATE_BODY = """
            {"label":"Laptop","client_id":"claude-code","scopes":["agent.read"],
             "expires_in_days":30,"current_password":"Correct-Passw0rd!","code":"123 456"}""";

    private final AgentTokenService service = mock(AgentTokenService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AgentTokenController(service),
                        new AgentTokenExchangeController(service))
                .addPlaceholderValue("app.api.private-path", "/api/users")
                .addPlaceholderValue("app.api.public-path", "/api/users/public")
                .setControllerAdvice(new GlobalExceptionHandler(Clock.systemUTC()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        signIn(new GatewayPrincipal("user", USER, null, "session-1"));
    }

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(GatewayPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    @Test
    void createAnswers201WithTheSecretAndNoStore() throws Exception {
        when(service.create(any(), any())).thenReturn(new AgentTokenCreateResponse(UUID.randomUUID(), SECRET,
                "claude-code", "Laptop", List.of("agent.read"), NOW, NOW.plus(Duration.ofDays(30))));

        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.token").value(SECRET))
                .andExpect(jsonPath("$.client_id").value("claude-code"))
                .andExpect(jsonPath("$.scopes[0]").value("agent.read"))
                .andExpect(jsonPath("$.expires_at").exists());
        verify(service).create(USER, new ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateRequest(
                "Laptop", "claude-code", List.of("agent.read"), 30, "Correct-Passw0rd!", "123456"));
    }

    @Test
    void createWithoutAPasswordIsAValidationProblem() throws Exception {
        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Laptop\",\"client_id\":\"claude-code\",\"scopes\":[\"agent.read\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/validation"));
        verifyNoInteractions(service);
    }

    @Test
    void createWithAMalformedClientIdOrCodeIsAValidationProblem() throws Exception {
        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content("""
                        {"label":"x","client_id":"Not Valid!","scopes":["agent.read"],"current_password":"p"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content("""
                        {"label":"x","client_id":"codex","scopes":["agent.read"],"current_password":"p","code":"12"}"""))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void aWrongPasswordIsA400InvalidPasswordNotA401() throws Exception {
        when(service.create(any(), any())).thenThrow(ApiException.invalidPassword());

        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/invalid-password"));
    }

    @Test
    void anIneligibleAccountIsA403() throws Exception {
        when(service.create(any(), any())).thenThrow(ApiException.agentAccountIneligible());

        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/agent-account-ineligible"));
    }

    @Test
    void aPrincipalWithoutASessionIsRefusedOnEveryManagementRoute() throws Exception {
        signIn(new GatewayPrincipal("user", USER, null, null));

        mvc.perform(post("/api/users/auth/agent-tokens").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/access-denied"));
        mvc.perform(get("/api/users/auth/agent-tokens")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/users/auth/agent-tokens/" + UUID.randomUUID())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void aServicePrincipalIsRefused() throws Exception {
        signIn(new GatewayPrincipal("service", null, "some-service", null));

        mvc.perform(get("/api/users/auth/agent-tokens")).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void listAnswersSnakeCaseRowsWithNoStoreAndNoSecret() throws Exception {
        AgentPersonalAccessToken token = AgentPersonalAccessToken.create(USER, ORG, "codex", "Desk",
                "h".repeat(43), "wxyz", new java.util.TreeSet<>(java.util.Set.of("agent.read")), NOW,
                NOW.plusSeconds(3600));
        when(service.list(USER)).thenReturn(List.of(AgentTokenSummaryResponse.of(token, NOW)));

        mvc.perform(get("/api/users/auth/agent-tokens"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].token_hint").value("wxyz"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].last_used_at").doesNotExist())
                .andExpect(jsonPath("$[0].token").doesNotExist())
                .andExpect(jsonPath("$[0].token_hash").doesNotExist());
    }

    @Test
    void revokeAnswers204AndPassesTheCallerAndTheToken() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete("/api/users/auth/agent-tokens/" + id)).andExpect(status().isNoContent());

        verify(service).revoke(USER, id);
    }

    @Test
    void revokeWhileRedisIsDownAnswers503() throws Exception {
        UUID id = UUID.randomUUID();
        org.mockito.Mockito.doThrow(ApiException.storageUnavailable()).when(service).revoke(USER, id);

        mvc.perform(delete("/api/users/auth/agent-tokens/" + id))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/storage-unavailable"));
    }

    @Test
    void exchangeIsPublicAnswers200WithTheJwtAndNoStore() throws Exception {
        signOut();
        UUID pat = UUID.randomUUID();
        when(service.exchange(SECRET)).thenReturn(new AgentTokenExchangeResponse("signed.jwt", "Bearer",
                NOW.plusSeconds(600), "jti-1", pat, "agent.read"));

        mvc.perform(post("/api/users/public/auth/agent-tokens/exchange").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pat\":\"" + SECRET + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.access_token").value("signed.jwt"))
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.pat_id").value(pat.toString()))
                .andExpect(jsonPath("$.scope").value("agent.read"))
                .andExpect(jsonPath("$.jti").value("jti-1"));
    }

    @Test
    void exchangeOfAnInvalidTokenIsA401WithTheAgentTokenInvalidType() throws Exception {
        signOut();
        when(service.exchange(SECRET)).thenThrow(ApiException.agentTokenInvalid());

        mvc.perform(post("/api/users/public/auth/agent-tokens/exchange").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pat\":\"" + SECRET + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/agent-token-invalid"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(SECRET))));
    }

    @Test
    void exchangeWithAMissingSecretIsAValidationProblem() throws Exception {
        signOut();

        mvc.perform(post("/api/users/public/auth/agent-tokens/exchange").contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/validation"));
        verifyNoInteractions(service);
    }

    @Test
    void exchangeWhileRedisIsDownAnswers503() throws Exception {
        signOut();
        when(service.exchange(SECRET)).thenThrow(ApiException.storageUnavailable());

        mvc.perform(post("/api/users/public/auth/agent-tokens/exchange").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pat\":\"" + SECRET + "\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void exchangeRateLimitIsA429() throws Exception {
        signOut();
        when(service.exchange(SECRET)).thenThrow(ApiException.tooManyAttempts(Duration.ofSeconds(30)));

        mvc.perform(post("/api/users/public/auth/agent-tokens/exchange").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pat\":\"" + SECRET + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.retry_after_seconds").value(30));
    }

    private static void signOut() {
        SecurityContextHolder.clearContext();
    }
}

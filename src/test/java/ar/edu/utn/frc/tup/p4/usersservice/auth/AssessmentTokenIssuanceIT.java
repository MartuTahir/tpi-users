package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AssessmentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.RequestLogFilter;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "users.scopes.catalog=users.assessment.issue:users-service,"
                + "users.profile.read:users-service,assessment.ingest:ingest-service,assessment.git:ingest-service,"
                + "assessment.ai:ingest-service,assessment.submit:ingest-service")
class AssessmentTokenIssuanceIT extends AbstractIntegrationTest {

    private static final String AUTHORIZED_CLIENT = "practical-challenge-service";
    private static final String UNAUTHORIZED_CLIENT = "other-assessment-client";
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID ATTEMPT_ID = UUID.randomUUID();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final String AUTHORIZATION_MARKER = "authorization-secret-marker";

    private ListAppender<ILoggingEvent> appender;
    private Logger root;

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired ServiceClientRepository clients;
    @Autowired PasswordEncoder passwords;
    @Autowired SigningKeyProvider keys;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean AssessmentRevocationStore revocations;

    @BeforeEach
    void captureRequestLogs() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void stopCapturingRequestLogs() {
        root.detachAppender(appender);
    }

    @BeforeEach
    void provisionTestClients() {
        redis.delete(AssessmentRevocationStore.key(ATTEMPT_ID));
        clients.findByClientIdAndDeletedAtIsNull(AUTHORIZED_CLIENT).orElseGet(() ->
                clients.saveAndFlush(ServiceClient.create(AUTHORIZED_CLIENT, passwords.encode("hash"),
                        "Assessment issuer", Set.of("assessment.ingest", "assessment.git", "assessment.ai",
                                "assessment.submit", "users.profile.read", "users.assessment.issue"),
                        Set.of("assessment"))));
        clients.findByClientIdAndDeletedAtIsNull(UNAUTHORIZED_CLIENT).orElseGet(() ->
                clients.saveAndFlush(ServiceClient.create(UNAUTHORIZED_CLIENT, passwords.encode("hash"),
                        "No token type grant", Set.of("assessment.ingest"))));
    }

    @Test
    void authorizedClientGetsUniqueSignedAssessmentTokensWithExactClaimsAndExpiry() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        String requestBody = body(expiresAt, "[\"assessment.ingest\",\"assessment.git\"]");
        HttpResponse<String> first = request(AUTHORIZED_CLIENT, "users.assessment.issue", requestBody);
        assertThat(redis.opsForValue().get(AssessmentRevocationStore.key(ATTEMPT_ID)))
                .isEqualTo(Long.toString(expiresAt.getEpochSecond()));
        assertThat(redis.getExpire(AssessmentRevocationStore.key(ATTEMPT_ID)))
                .isBetween(3598L, 3600L);
        HttpResponse<String> second = request(AUTHORIZED_CLIENT, "users.assessment.issue", requestBody);

        assertThat(first.statusCode()).isEqualTo(200);
        JsonNode response = json.readTree(first.body());
        JsonNode secondResponse = json.readTree(second.body());
        assertThat(response.has("access_token")).isTrue();
        assertThat(response.has("token_type")).isTrue();
        assertThat(response.has("expires_at")).isTrue();
        assertThat(response.has("jti")).isTrue();
        assertThat(response.has("accessToken")).isFalse();
        assertThat(response.has("tokenType")).isFalse();
        assertThat(response.has("expiresAt")).isFalse();
        String compact = response.get("access_token").asText();
        SignedJWT token = SignedJWT.parse(compact);
        var jwt = token.getJWTClaimsSet();
        assertThat(token.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(token.getHeader().getKeyID()).isEqualTo("dev");
        assertThat(token.getHeader().getType().getType()).isEqualTo("JWT");
        assertThat(token.verify(new RSASSAVerifier(
                keys.publicJwks().getKeyByKeyId("dev").toRSAKey()))).isTrue();
        assertThat(jwt.getStringClaim("type")).isEqualTo("assessment");
        assertThat(jwt.getSubject()).isEqualTo(STUDENT_ID.toString());
        assertThat(jwt.getStringClaim("aid")).isEqualTo(ATTEMPT_ID.toString());
        assertThat(jwt.getStringClaim("scope")).isEqualTo("assessment.git assessment.ingest");
        assertThat(jwt.getAudience()).containsExactly("ingest-service");
        assertThat(token.getPayload().toJSONObject().get("aud")).isEqualTo("ingest-service");
        assertThat(jwt.getExpirationTime().toInstant()).isEqualTo(expiresAt);
        assertThat(response.get("expires_at").asText()).isEqualTo(expiresAt.toString());
        assertThat(response.get("token_type").asText()).isEqualTo("Bearer");
        assertThat(jwt.getJWTID()).isEqualTo(response.get("jti").asText());
        assertThat(jwt.getJWTID()).isNotEqualTo(secondResponse.get("jti").asText());
        assertThat(redis.opsForValue().get(AssessmentRevocationStore.key(ATTEMPT_ID)))
                .isEqualTo(Long.toString(expiresAt.getEpochSecond()));
        assertThat(jwt.getClaim("roles")).isNull();
        assertThat(jwt.getClaim("sid")).isNull();
        assertThat(jwt.getClaim("est")).isNull();
        assertThat(jwt.getClaim("pwd")).isNull();
        assertThat(jwt.getClaim("onb")).isNull();
        assertThat(jwt.getClaim("on_behalf_of")).isNull();
        List<String> requestLogs = appender.list.stream()
                .filter(event -> RequestLogFilter.class.getName().equals(event.getLoggerName()))
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("POST /api/users/auth/assessment-tokens"))
                .toList();
        assertThat(requestLogs).hasSize(2).allSatisfy(message ->
                assertThat(message).doesNotContain(compact, AUTHORIZATION_MARKER, requestBody,
                        STUDENT_ID.toString(), ATTEMPT_ID.toString()));
    }

    @Test
    void markerExpiryExtendsToLaterIssueAndNeverShortensForEarlierIssue() throws Exception {
        Instant initialExpiry = Instant.now().plusSeconds(900).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertThat(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(initialExpiry)).statusCode())
                .isEqualTo(200);
        String key = AssessmentRevocationStore.key(ATTEMPT_ID);
        assertThat(redis.opsForValue().get(key)).isEqualTo(Long.toString(initialExpiry.getEpochSecond()));

        Instant earlierExpiry = initialExpiry.minusSeconds(300);
        assertThat(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(earlierExpiry)).statusCode())
                .isEqualTo(200);
        assertThat(redis.opsForValue().get(key)).isEqualTo(Long.toString(initialExpiry.getEpochSecond()));

        Instant laterExpiry = initialExpiry.plusSeconds(600);
        assertThat(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(laterExpiry)).statusCode())
                .isEqualTo(200);
        assertThat(redis.opsForValue().get(key)).isEqualTo(Long.toString(laterExpiry.getEpochSecond()));
        // 900 s from the first expiry plus 600 s: about 1500. The three requests above take
        // a few seconds on a loaded machine, so the lower bound leaves room for that without
        // letting the 900 s or the 1200 s of a marker that did not extend pass.
        assertThat(redis.getExpire(key)).isBetween(1470L, 1500L);
    }

    @Test
    void failedRedisWriteReturnsProblemWithoutMintingOrLeavingAMarker() throws Exception {
        UUID failedAttemptId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        doThrow(new IllegalStateException("redis unavailable")).when(revocations)
                .authorize(eq(failedAttemptId), eq(expiresAt.getEpochSecond()), anyLong());

        HttpResponse<String> response = request(AUTHORIZED_CLIENT, "users.assessment.issue",
                body(expiresAt).replace(ATTEMPT_ID.toString(), failedAttemptId.toString()));

        assertProblem(response, 503, "storage-unavailable");
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.has("access_token")).isFalse();
        assertThat(response.body()).doesNotContain("opaque-signed-token");
        assertThat(redis.hasKey(AssessmentRevocationStore.key(failedAttemptId))).isFalse();
    }

    @Test
    void aRevocationIsReportedOnTheAuditTopicWithTheServiceAndTheAttemptButNoToken() throws Exception {
        UUID attempt = UUID.randomUUID();
        assertProblem(revoke(UNAUTHORIZED_CLIENT, "users.assessment.issue", attempt.toString()),
                403, "access-denied");
        // A refused revocation changes nothing, so it reports nothing.
        assertThat(countOutboxEvents(attempt, "ASSESSMENT_TOKEN_REVOKED")).isZero();

        assertThat(revoke(AUTHORIZED_CLIENT, "users.assessment.issue", attempt.toString()).statusCode())
                .isEqualTo(204);

        assertThat(countOutboxEvents(attempt, "ASSESSMENT_TOKEN_REVOKED", AUDIT_TOPIC)).isEqualTo(1);
        assertThat(countOutboxEvents(attempt, "ASSESSMENT_TOKEN_REVOKED", USERS_TOPIC)).isZero();
        JsonNode payload = outboxPayload(findOutboxEvent(attempt, "ASSESSMENT_TOKEN_REVOKED", AUDIT_TOPIC));
        assertThat(payload.get("client_id").asText()).isEqualTo(AUTHORIZED_CLIENT);
        assertThat(payload.get("attempt_id").asText()).isEqualTo(attempt.toString());
        assertThat(payload.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("client_id", "attempt_id", "occurred_at");
    }

    @Test
    void aRevocationWithoutOrganizationIsRefusedAndLeavesTheAttemptAlive() throws Exception {
        UUID attempt = UUID.randomUUID();
        redis.opsForValue().set(AssessmentRevocationStore.key(attempt), "1");

        assertProblem(revoke(AUTHORIZED_CLIENT, "users.assessment.issue", attempt.toString(), null),
                403, "organization-required");

        assertThat(redis.hasKey(AssessmentRevocationStore.key(attempt))).isTrue();
        assertThat(countOutboxEvents(attempt, "ASSESSMENT_TOKEN_REVOKED")).isZero();
    }

    @Test
    void revokeIsIdempotentAndUsesTheIssuanceAuthorization() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertThat(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt)).statusCode())
                .isEqualTo(200);
        String key = AssessmentRevocationStore.key(ATTEMPT_ID);
        assertThat(redis.hasKey(key)).isTrue();

        assertThat(revoke(AUTHORIZED_CLIENT, "users.assessment.issue", ATTEMPT_ID.toString()).statusCode())
                .isEqualTo(204);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(revoke(AUTHORIZED_CLIENT, "users.assessment.issue", ATTEMPT_ID.toString()).statusCode())
                .isEqualTo(204);

        assertThat(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt)).statusCode())
                .isEqualTo(200);
        assertThat(redis.hasKey(key)).isTrue();
        assertProblem(revoke(UNAUTHORIZED_CLIENT, "users.assessment.issue", ATTEMPT_ID.toString()),
                403, "access-denied");
        assertThat(redis.hasKey(key)).isTrue();
        assertProblem(revoke(AUTHORIZED_CLIENT, "", ATTEMPT_ID.toString()), 403, "access-denied");
        assertThat(redis.hasKey(key)).isTrue();
        assertProblem(revoke("person", "users.assessment.issue", ATTEMPT_ID.toString()), 403, "access-denied");
        assertThat(redis.hasKey(key)).isTrue();
        assertProblem(revoke(null, "", ATTEMPT_ID.toString()), 401, "not-authenticated");
        assertThat(redis.hasKey(key)).isTrue();
        assertProblem(revoke(AUTHORIZED_CLIENT, "users.assessment.issue", "not-a-uuid"), 400, "validation");
        assertThat(redis.hasKey(key)).isTrue();
        List<String> deleteLogs = appender.list.stream()
                .filter(event -> RequestLogFilter.class.getName().equals(event.getLoggerName()))
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("DELETE /api/users/auth/assessment-tokens/"))
                .toList();
        assertThat(deleteLogs).isNotEmpty().allSatisfy(message ->
                assertThat(message).doesNotContain(AUTHORIZATION_MARKER, "assessment:"));
    }

    @Test
    void sameScopeWithoutGrantAndMissingIssuanceScopeAreForbidden() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertProblem(request(UNAUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt)), 403,
                "access-denied");
        assertProblem(request(AUTHORIZED_CLIENT, "", body(expiresAt)), 403, "access-denied");
    }

    @Test
    void personIsForbiddenAndAnonymousRequestIsIdentityFailure() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertProblem(request("person", "users.assessment.issue", body(expiresAt)), 403, "access-denied");
        assertProblem(request(null, "", body(expiresAt)), 401, "not-authenticated");
    }

    @Test
    void assessmentValidationErrorsDoNotProduceTokens() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertProblem(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt,
                "[\"INGEST\"]")), 400, "validation");
        assertProblem(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt,
                "[]")), 400, "validation");
        assertProblem(request(AUTHORIZED_CLIENT, "users.assessment.issue", body(expiresAt,
                "[\"assessment.ingest\",\"assessment.git\"]", "other-service")), 400, "validation");
        String narrowClient = "narrow-assessment-client";
        clients.findByClientIdAndDeletedAtIsNull(narrowClient).orElseGet(() -> clients.saveAndFlush(
                ServiceClient.create(narrowClient, passwords.encode("hash"), "Narrow scopes",
                        Set.of("assessment.ingest"), Set.of("assessment"))));
        assertProblem(request(narrowClient, "users.assessment.issue",
                body(expiresAt, "[\"assessment.git\"]")), 400, "validation");
        String invalidScopeClient = "invalid-assessment-scope-client";
        clients.findByClientIdAndDeletedAtIsNull(invalidScopeClient).orElseGet(() -> clients.saveAndFlush(
                ServiceClient.create(invalidScopeClient, passwords.encode("hash"), "Invalid assessment scope",
                        Set.of("assessment.unconfigured"), Set.of("assessment"))));
        assertProblem(request(invalidScopeClient, "users.assessment.issue",
                body(expiresAt, "[\"assessment.unconfigured\"]", "submit-service")), 400, "validation");
        assertProblem(request(AUTHORIZED_CLIENT, "users.assessment.issue", "{}"), 400, "validation");
        JsonNode missingFields = json.readTree(request(AUTHORIZED_CLIENT, "users.assessment.issue", "{}").body());
        assertThat(missingFields.get("detail").asText())
                .contains("student_id", "attempt_id", "expires_at")
                .doesNotContain("studentId", "attemptId", "expiresAt");
    }

    @Test
    void clientCredentialsRejectsAssessmentScopesAndKeepsTheDedicatedAssessmentPath() throws Exception {
        for (String assessmentScope : AssessmentTokenService.ASSESSMENT_SCOPES) {
            HttpResponse<String> rejected = clientCredentials(assessmentScope, "ingest-service");
            assertProblem(rejected, 400, "validation");
            JsonNode problem = json.readTree(rejected.body());
            assertThat(problem.get("detail").asText()).doesNotContain("Issuable scopes");
            assertThat(problem.has("access_token")).isFalse();
        }
        assertProblem(clientCredentials("assessment.git users.profile.read", "ingest-service"), 400, "validation");

        HttpResponse<String> serviceResponse = clientCredentials("users.profile.read", "users-service");
        assertThat(serviceResponse.statusCode()).isEqualTo(200);
        JsonNode serviceBody = json.readTree(serviceResponse.body());
        assertThat(serviceBody.has("access_token")).isTrue();
        assertThat(serviceBody.has("accessToken")).isFalse();
        assertThat(serviceBody.has("token_type")).isTrue();
        assertThat(serviceBody.has("expires_in")).isTrue();
        SignedJWT serviceToken = SignedJWT.parse(serviceBody.get("access_token").asText());
        assertThat(serviceToken.getJWTClaimsSet().getStringClaim("type")).isEqualTo("service");

        HttpResponse<String> issuanceScopeResponse = clientCredentials("users.assessment.issue", "users-service");
        assertThat(issuanceScopeResponse.statusCode()).isEqualTo(200);
        SignedJWT issuanceScopeToken = SignedJWT.parse(
                json.readTree(issuanceScopeResponse.body()).get("access_token").asText());
        assertThat(issuanceScopeToken.getJWTClaimsSet().getStringClaim("type")).isEqualTo("service");

        Instant expiresAt = Instant.now().plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        HttpResponse<String> assessmentResponse = request(AUTHORIZED_CLIENT,
                "users.assessment.issue", body(expiresAt, "[\"assessment.git\"]"));
        assertThat(assessmentResponse.statusCode()).isEqualTo(200);
        String compact = json.readTree(assessmentResponse.body()).get("access_token").asText();
        assertThat(SignedJWT.parse(compact).getJWTClaimsSet().getStringClaim("type")).isEqualTo("assessment");
    }

    private HttpResponse<String> clientCredentials(String scope, String audience) throws Exception {
        String requestBody = "{\"client_id\":\"" + AUTHORIZED_CLIENT
                + "\",\"client_secret\":\"hash\",\"grant_type\":\"client_credentials\","
                + "\"scope\":\"" + scope + "\",\"audience\":\"" + audience + "\"}";
        return CLIENT.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/public/auth/token"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> request(String serviceId, String scopes, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/auth/assessment-tokens"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + AUTHORIZATION_MARKER)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (serviceId != null) {
            if ("person".equals(serviceId)) {
                request.header("X-Principal-Type", "user")
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-User-Roles", "STUDENT");
            } else {
                request.header("X-Principal-Type", "service").header("X-Service-Id", serviceId);
                if (!scopes.isBlank()) {
                    request.header("X-Service-Scopes", scopes);
                }
            }
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> revoke(String serviceId, String scopes, String attemptId) throws Exception {
        return revoke(serviceId, scopes, attemptId, "00000000-0000-4000-8000-000000000001");
    }

    private HttpResponse<String> revoke(String serviceId, String scopes, String attemptId, String organizationId)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/auth/assessment-tokens/" + attemptId))
                .header("Authorization", "Bearer " + AUTHORIZATION_MARKER)
                .DELETE();
        if (serviceId != null) {
            if ("person".equals(serviceId)) {
                request.header("X-Principal-Type", "user")
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-User-Roles", "STUDENT");
            } else {
                request.header("X-Principal-Type", "service").header("X-Service-Id", serviceId);
                if (!scopes.isBlank()) {
                    request.header("X-Service-Scopes", scopes);
                }
                if (organizationId != null) {
                    request.header("X-Organization-Id", organizationId);
                }
            }
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String body(Instant expiresAt) {
        return body(expiresAt, "[\"assessment.ingest\"]", "ingest-service");
    }

    private String body(Instant expiresAt, String scopes) {
        return body(expiresAt, scopes, "ingest-service");
    }

    private String body(Instant expiresAt, String scopes, String audience) {
        return "{\"student_id\":\"" + STUDENT_ID + "\",\"attempt_id\":\"" + ATTEMPT_ID
                + "\",\"expires_at\":\"" + expiresAt + "\",\"audience\":\"" + audience
                + "\",\"scopes\":" + scopes + "}";
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) throws Exception {
        assertThat(response.statusCode()).as("problem body: %s", response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("type").asText()).endsWith("/" + type);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "users.scopes.catalog=users.assessment.issue:users-service,"
                + "assessment.ingest:ingest-service,assessment.git:ingest-service")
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
        clients.findByClientIdAndDeletedAtIsNull(AUTHORIZED_CLIENT).orElseGet(() ->
                clients.saveAndFlush(ServiceClient.create(AUTHORIZED_CLIENT, passwords.encode("hash"),
                        "Assessment issuer", Set.of("assessment.ingest", "assessment.git"),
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
        HttpResponse<String> second = request(AUTHORIZED_CLIENT, "users.assessment.issue", requestBody);

        assertThat(first.statusCode()).isEqualTo(200);
        JsonNode response = json.readTree(first.body());
        JsonNode secondResponse = json.readTree(second.body());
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
        String unconfiguredClient = "unconfigured-assessment-client";
        clients.findByClientIdAndDeletedAtIsNull(unconfiguredClient).orElseGet(() -> clients.saveAndFlush(
                ServiceClient.create(unconfiguredClient, passwords.encode("hash"), "Unconfigured scope",
                        Set.of("assessment.submit"), Set.of("assessment"))));
        assertProblem(request(unconfiguredClient, "users.assessment.issue",
                body(expiresAt, "[\"assessment.submit\"]", "submit-service")), 400, "validation");
        assertProblem(request(AUTHORIZED_CLIENT, "users.assessment.issue", "{}"), 400, "validation");
    }

    @Test
    void clientCredentialsEndpointRemainsServiceOnly() throws Exception {
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/public/auth/token"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"client_id\":\"" + AUTHORIZED_CLIENT
                        + "\",\"client_secret\":\"hash\",\"grant_type\":\"client_credentials\","
                        + "\"scope\":\"assessment.ingest\",\"audience\":\"ingest-service\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        String compact = json.readTree(response.body()).get("access_token").asText();
        assertThat(SignedJWT.parse(compact).getJWTClaimsSet().getStringClaim("type")).isEqualTo("service");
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

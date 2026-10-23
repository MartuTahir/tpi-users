package ar.edu.utn.frc.tup.p4.usersservice.users.providers.gitlab;

import ar.edu.utn.frc.tup.p4.usersservice.config.GitlabProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * GitLab adapter against a local stand-in. No network.
 */
class GitlabProviderClientTest {

    private static final String SECRET = "s3cr3t-that-must-never-leak";
    private static final String REDIRECT = "http://front/vinculacion/callback";

    private HttpServer server;
    private String base;
    private GitlabProviderClient client;

    private final AtomicReference<String> tokenContentType = new AtomicReference<>();
    private final AtomicReference<String> tokenBody = new AtomicReference<>();
    private final AtomicInteger tokenStatus = new AtomicInteger(200);
    private final AtomicReference<String> tokenResponse = new AtomicReference<>(
            "{\"access_token\":\"tok-1\",\"refresh_token\":\"ref-1\",\"token_type\":\"Bearer\"}");
    private final AtomicReference<String> userAuthorization = new AtomicReference<>();
    private final AtomicInteger userStatus = new AtomicInteger(200);
    private final AtomicReference<String> userBody = new AtomicReference<>(
            "{\"id\":4242,\"username\":\"ada\",\"email\":\"ada@utn.edu.ar\","
                    + "\"confirmed_at\":\"2024-05-01T10:00:00.000Z\"}");

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/oauth/token", ex -> {
            tokenContentType.set(firstHeader(ex.getRequestHeaders().get("Content-Type")));
            tokenBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, tokenStatus.get(), tokenResponse.get());
        });
        server.createContext("/api/v4/user", ex -> {
            userAuthorization.set(firstHeader(ex.getRequestHeaders().get("Authorization")));
            respond(ex, userStatus.get(), userBody.get());
        });
        server.start();
        base = "http://localhost:" + server.getAddress().getPort();
        client = new GitlabProviderClient(props("read_user", null), base);
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static GitlabProviderProperties props(String scope, String baseUrl) {
        return new GitlabProviderProperties(true, "cid-1", SECRET, REDIRECT, scope, baseUrl);
    }

    @Test
    void authorization_url_carries_the_consent_parameters() {
        var params = UriComponentsBuilder.fromUriString(client.authorizationUrl("st-1").toString())
                .build().getQueryParams();

        assertThat(client.authorizationUrl("st-1").toString()).startsWith(base + "/oauth/authorize");
        assertThat(params.getFirst("client_id")).isEqualTo("cid-1");
        assertThat(params.getFirst("response_type")).isEqualTo("code");
        assertThat(params.getFirst("state")).isEqualTo("st-1");
        assertThat(params.getFirst("redirect_uri")).isEqualTo(REDIRECT);
        assertThat(params.getFirst("scope")).isEqualTo("read_user");
    }

    @Test
    void the_scope_comes_from_the_configuration() {
        GitlabProviderClient custom = new GitlabProviderClient(props("read_user read_api", null), base);

        // getQuery() is decoded, so the space between scopes is visible.
        assertThat(custom.authorizationUrl("st-1").getQuery()).contains("scope=read_user read_api");
    }

    @Test
    void a_blank_scope_falls_back_to_read_user() {
        assertThat(new GitlabProviderClient(props("  ", null), base)
                .authorizationUrl("st-1").getQuery()).contains("scope=read_user");
        assertThat(new GitlabProviderClient(props(null, null), base)
                .authorizationUrl("st-1").getQuery()).contains("scope=read_user");
    }

    @Test
    void the_base_url_is_configurable_and_normalized() {
        assertThat(new GitlabProviderClient(props("read_user", "https://git.example.test///"))
                .authorizationUrl("st").toString()).startsWith("https://git.example.test/oauth/authorize");
        assertThat(new GitlabProviderClient(props("read_user", null))
                .authorizationUrl("st").toString()).startsWith("https://gitlab.com/oauth/authorize");
        assertThat(new GitlabProviderClient(props("read_user", "  "))
                .authorizationUrl("st").toString()).startsWith("https://gitlab.com/oauth/authorize");
    }

    @Test
    void provider_is_gitlab() {
        assertThat(client.provider().name()).isEqualTo("GITLAB");
    }

    @Test
    void exchange_posts_the_form_and_keeps_the_numeric_id_and_the_email() {
        var identity = client.exchange("code-1");

        assertThat(tokenContentType.get()).contains("application/x-www-form-urlencoded");
        assertThat(tokenBody.get()).contains("grant_type=authorization_code");
        assertThat(tokenBody.get()).contains("code=code-1");
        assertThat(tokenBody.get()).contains("client_id=cid-1");
        assertThat(tokenBody.get()).contains("client_secret=" + SECRET);
        assertThat(tokenBody.get()).contains("redirect_uri=http%3A%2F%2Ffront%2Fvinculacion%2Fcallback");
        assertThat(userAuthorization.get()).isEqualTo("Bearer tok-1");
        assertThat(identity.externalUserId()).isEqualTo("4242");
        assertThat(identity.username()).isEqualTo("ada");
        assertThat(identity.authorEmail()).isEqualTo("ada@utn.edu.ar");
    }

    @Test
    void a_missing_id_is_an_invalid_identity() {
        userBody.set("{\"username\":\"ada\",\"email\":\"ada@utn.edu.ar\",\"confirmed_at\":\"2024-05-01\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_INVALID_IDENTITY);
    }

    @Test
    void a_blank_username_is_an_invalid_identity() {
        userBody.set("{\"id\":4242,\"username\":\" \",\"email\":\"ada@utn.edu.ar\","
                + "\"confirmed_at\":\"2024-05-01\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_INVALID_IDENTITY);
    }

    @Test
    void a_missing_email_is_an_invalid_identity() {
        userBody.set("{\"id\":4242,\"username\":\"ada\",\"confirmed_at\":\"2024-05-01\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_INVALID_IDENTITY);
    }

    @Test
    void an_unconfirmed_email_is_an_invalid_identity() {
        userBody.set("{\"id\":4242,\"username\":\"ada\",\"email\":\"ada@utn.edu.ar\","
                + "\"confirmed_at\":null}");

        assertExchangeFails(ErrorTypes.PROVIDER_INVALID_IDENTITY);
    }

    @Test
    void a_rejected_code_is_an_invalid_link_state_and_logs_no_secret() {
        tokenStatus.set(400);
        tokenResponse.set("{\"error\":\"invalid_grant\"}");

        List<ILoggingEvent> logs = logsOf(() -> client.exchange("code-1"));

        assertThat(logs).anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("HTTP 400"));
        assertNoSensitiveData(logs);
        assertExchangeFails(ErrorTypes.INVALID_LINK_STATE);
    }

    @Test
    void an_error_field_in_a_successful_token_answer_is_an_invalid_link_state() {
        tokenResponse.set("{\"error\":\"invalid_grant\"}");

        assertExchangeFails(ErrorTypes.INVALID_LINK_STATE);
    }

    @Test
    void invalid_client_credentials_are_unavailable_not_a_bad_state() {
        tokenStatus.set(401);
        tokenResponse.set("{\"error\":\"invalid_client\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void a_token_server_error_is_unavailable() {
        tokenStatus.set(503);
        tokenResponse.set("nope");

        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void an_empty_access_token_is_unavailable() {
        tokenResponse.set("{\"access_token\":\"\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void a_user_endpoint_error_is_unavailable() {
        userStatus.set(500);
        userBody.set("nope");

        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void a_rejected_user_token_is_unavailable() {
        userStatus.set(401);
        userBody.set("{\"message\":\"401 Unauthorized\"}");

        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void an_unreachable_provider_is_unavailable_and_logs_no_secret() {
        server.stop(0);
        server = null;

        List<ILoggingEvent> logs = logsOf(() -> client.exchange("code-1"));

        assertNoSensitiveData(logs);
        assertExchangeFails(ErrorTypes.PROVIDER_UNAVAILABLE);
    }

    @Test
    void an_invalid_identity_logs_no_email() {
        userBody.set("{\"id\":4242,\"username\":\"ada\",\"email\":\"ada@utn.edu.ar\",\"confirmed_at\":null}");

        List<ILoggingEvent> logs = logsOf(() -> client.exchange("code-1"));

        assertNoSensitiveData(logs);
    }

    private void assertExchangeFails(Object expectedType) {
        assertThatThrownBy(() -> client.exchange("code-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(expectedType));
    }

    /** Runs an exchange that must fail and returns what the adapter logged meanwhile. */
    private static List<ILoggingEvent> logsOf(Runnable exchange) {
        Logger logger = (Logger) LoggerFactory.getLogger(GitlabProviderClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThatThrownBy(exchange::run).isInstanceOf(ApiException.class);
        } finally {
            logger.detachAppender(logs);
        }
        return logs.list;
    }

    private static void assertNoSensitiveData(List<ILoggingEvent> logs) {
        assertThat(logs).noneSatisfy(event -> assertThat(event.getFormattedMessage())
                .containsAnyOf(SECRET, "code-1", "tok-1", "ref-1", "ada@utn.edu.ar"));
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String firstHeader(List<String> values) {
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}

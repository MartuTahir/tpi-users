package ar.edu.utn.frc.tup.p4.usersservice.users.providers.bitbucket;

import ar.edu.utn.frc.tup.p4.usersservice.config.BitbucketProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bitbucket Cloud adapter against a local stand-in. No network.
 */
class BitbucketProviderClientTest {

    private static final String SECRET = "s3cr3t-that-must-never-leak";

    private HttpServer server;
    private String base;
    private BitbucketProviderClient client;

    private final AtomicReference<String> tokenAuthorization = new AtomicReference<>();
    private final AtomicReference<String> tokenContentType = new AtomicReference<>();
    private final AtomicReference<String> tokenBody = new AtomicReference<>();
    private final AtomicInteger tokenStatus = new AtomicInteger(200);
    private final AtomicReference<String> tokenResponse = new AtomicReference<>(
            "{\"access_token\":\"tok-1\",\"refresh_token\":\"ref-1\",\"token_type\":\"bearer\"}");
    private final AtomicReference<String> userAuthorization = new AtomicReference<>();
    private final AtomicInteger userStatus = new AtomicInteger(200);
    private final AtomicReference<String> userBody = new AtomicReference<>(
            "{\"uuid\":\"{11111111-2222-3333-4444-555555555555}\",\"nickname\":\"ada\",\"display_name\":\"Ada\"}");
    private final AtomicInteger emailStatus = new AtomicInteger(200);
    private final AtomicReference<String> emailBody = new AtomicReference<>(
            "{\"values\":[{\"email\":\"other@utn.edu.ar\",\"is_primary\":false,\"is_confirmed\":true},"
                    + "{\"email\":\"ada@utn.edu.ar\",\"is_primary\":true,\"is_confirmed\":true}]}");

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/site/oauth2/access_token", ex -> {
            tokenAuthorization.set(firstHeader(ex.getRequestHeaders().get("Authorization")));
            tokenContentType.set(firstHeader(ex.getRequestHeaders().get("Content-Type")));
            tokenBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, tokenStatus.get(), tokenResponse.get());
        });
        server.createContext("/2.0/user/emails", ex -> {
            respond(ex, emailStatus.get(), emailBody.get());
        });
        server.createContext("/2.0/user", ex -> {
            userAuthorization.set(firstHeader(ex.getRequestHeaders().get("Authorization")));
            respond(ex, userStatus.get(), userBody.get());
        });
        server.start();
        base = "http://localhost:" + server.getAddress().getPort();
        client = new BitbucketProviderClient(
                new BitbucketProviderProperties(true, "cid-1", SECRET, "http://front/vinculacion/callback"),
                base, base);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void authorization_url_has_no_scope() {
        var params = UriComponentsBuilder.fromUriString(client.authorizationUrl("st-1").toString())
                .build().getQueryParams();

        assertThat(client.authorizationUrl("st-1").toString()).startsWith(base + "/site/oauth2/authorize");
        assertThat(params.getFirst("client_id")).isEqualTo("cid-1");
        assertThat(params.getFirst("response_type")).isEqualTo("code");
        assertThat(params.getFirst("state")).isEqualTo("st-1");
        assertThat(params.getFirst("redirect_uri")).isEqualTo("http://front/vinculacion/callback");
        assertThat(params.containsKey("scope")).isFalse();
    }

    @Test
    void exchange_uses_basic_auth_and_keeps_the_uuid_and_primary_email() {
        var identity = client.exchange("code-1");

        assertThat(tokenAuthorization.get()).isEqualTo("Basic " + Base64.getEncoder()
                .encodeToString("cid-1:s3cr3t-that-must-never-leak".getBytes(StandardCharsets.UTF_8)));
        assertThat(tokenContentType.get()).contains("application/x-www-form-urlencoded");
        assertThat(tokenBody.get()).contains("grant_type=authorization_code");
        assertThat(tokenBody.get()).contains("code=code-1");
        assertThat(tokenBody.get()).contains(
                "redirect_uri=http%3A%2F%2Ffront%2Fvinculacion%2Fcallback");
        assertThat(tokenBody.get()).doesNotContain("scope");
        assertThat(userAuthorization.get()).isEqualTo("Bearer tok-1");
        assertThat(identity.externalUserId()).isEqualTo("{11111111-2222-3333-4444-555555555555}");
        assertThat(identity.username()).isEqualTo("ada");
        assertThat(identity.authorEmail()).isEqualTo("ada@utn.edu.ar");
    }

    @Test
    void nickname_falls_back_to_display_name() {
        userBody.set("{\"uuid\":\"{abc}\",\"nickname\":\"  \",\"display_name\":\"Ada Lovelace\"}");

        var identity = client.exchange("code-1");

        assertThat(identity.username()).isEqualTo("Ada Lovelace");
    }

    @Test
    void unconfirmed_primary_falls_back_to_the_first_confirmed_email() {
        emailBody.set("{\"values\":["
                + "{\"email\":\"primary@utn.edu.ar\",\"is_primary\":true,\"is_confirmed\":false},"
                + "{\"email\":\"first@utn.edu.ar\",\"is_primary\":false,\"is_confirmed\":true},"
                + "{\"email\":\"second@utn.edu.ar\",\"is_primary\":false,\"is_confirmed\":true}]}");

        assertThat(client.exchange("code-1").authorEmail()).isEqualTo("first@utn.edu.ar");
    }

    @Test
    void no_confirmed_email_is_an_invalid_identity() {
        emailBody.set("{\"values\":[{\"email\":\"ada@utn.edu.ar\",\"is_primary\":true,\"is_confirmed\":false}]}");

        assertThatThrownBy(() -> client.exchange("code-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
    }

    @Test
    void missing_uuid_or_name_is_an_invalid_identity() {
        userBody.set("{\"uuid\":\"\",\"nickname\":\"\",\"display_name\":\"\"}");

        assertThatThrownBy(() -> client.exchange("code-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
    }

    @Test
    void a_rejected_code_is_an_invalid_link_state() {
        tokenStatus.set(400);
        tokenResponse.set("{\"error\":\"invalid_grant\"}");
        Logger logger = (Logger) LoggerFactory.getLogger(BitbucketProviderClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThatThrownBy(() -> client.exchange("code-1"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).getType())
                            .isEqualTo(ErrorTypes.INVALID_LINK_STATE));
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).anySatisfy(event ->
                assertThat(event.getFormattedMessage()).contains("HTTP 400"));
        assertThat(logs.list).noneSatisfy(event ->
                assertThat(event.getFormattedMessage()).contains("code-1"));
    }

    @Test
    void a_provider_error_is_unavailable() {
        userStatus.set(500);
        userBody.set("nope");

        assertThatThrownBy(() -> client.exchange("code-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_UNAVAILABLE));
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

package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real adapter against a local HTTP server standing in for the gateway,
 * the same way CourseRosterClientTest stands in for the gateway.
 */
class BackofficeParameterClientTest {

    private static final String PATH = "/api/backoffice/parameters/PAR-26";

    private HttpServer server;
    private BackofficeParameterClient client;

    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestId = new AtomicReference<>();
    private final AtomicReference<String> tokenRequest = new AtomicReference<>();
    private final AtomicReference<String> rawBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext(PATH, ex -> {
            authorization.set(ex.getRequestHeaders().getFirst("Authorization"));
            requestId.set(ex.getRequestHeaders().getFirst("X-Request-Id"));
            if (rawBody.get() != null) {
                respond(ex, 200, rawBody.get());
                return;
            }
            respond(ex, status.get(), status.get() == 200
                    ? "{\"key\":\"PAR-26\","
                      + "\"value\":[\"frc.utn.edu.ar\"],\"version\":1}"
                    : "{\"status\":" + status.get() + ",\"code\":\"X\",\"message\":\"x\"}");
        });
        server.start();
        client = clientAgainst("http://localhost:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        MDC.clear();
    }

    private BackofficeParameterClient clientAgainst(String baseUrl) {
        BackofficeClientProperties props = new BackofficeClientProperties(
                baseUrl, "/api/backoffice/parameters", "backoffice-service",
                "backoffice.parameters.read", "PAR-26",
                Duration.ofMillis(500));
        return new BackofficeParameterClient((audience, scopes) -> {
            tokenRequest.set(audience + " " + String.join(",", scopes));
            return "svc-token";
        }, props);
    }

    @Test
    void a_200_returns_the_domains_and_version() {
        assertThat(client.fetchDomainParameter())
                .contains(new ParameterValue(List.of("frc.utn.edu.ar"), 1));
    }

    @Test
    void a_5xx_is_empty() {
        status.set(503);

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void a_404_is_empty() {
        status.set(404);

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void an_unreachable_gateway_is_empty() {
        server.stop(0);

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void a_200_without_value_or_version_is_empty() {
        rawBody.set("{\"key\":\"PAR-26\"}");

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void a_200_with_an_empty_body_is_empty() {
        rawBody.set("");

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void an_integer_parameter_is_read_with_its_version() {
        rawBody.set("{\"key\":\"PAR-26\",\"value\":5,\"version\":3}");

        assertThat(client.fetchIntegerParameter("PAR-26")).contains(new IntegerParameterValue(5, 3));
    }

    @Test
    void a_decimal_with_no_fraction_is_read_as_the_integer() {
        rawBody.set("{\"key\":\"PAR-26\",\"value\":5.0,\"version\":1}");

        assertThat(client.fetchIntegerParameter("PAR-26")).contains(new IntegerParameterValue(5, 1));
    }

    @Test
    void text_a_real_decimal_or_an_array_are_not_an_integer() {
        for (String value : new String[] {"\"5\"", "2.5", "[\"a\"]", "true", "null"}) {
            rawBody.set("{\"key\":\"PAR-26\",\"value\":" + value + ",\"version\":1}");

            assertThat(client.fetchIntegerParameter("PAR-26")).as(value).isEmpty();
        }
    }

    @Test
    void a_blank_key_is_never_fetched() {
        assertThat(client.fetchIntegerParameter("")).isEmpty();
        assertThat(client.fetchIntegerParameter(null)).isEmpty();
    }

    @Test
    void the_domain_parameter_still_rejects_a_value_that_is_not_an_array_of_text() {
        rawBody.set("{\"key\":\"PAR-26\",\"value\":5,\"version\":1}");

        assertThat(client.fetchDomainParameter()).isEmpty();
    }

    @Test
    void a_failure_signing_the_service_token_is_empty() {
        BackofficeClientProperties props = new BackofficeClientProperties(
                "http://localhost:" + server.getAddress().getPort(), "/api/backoffice/parameters",
                "backoffice-service", "backoffice.parameters.read",
                "PAR-26", Duration.ofMillis(500));
        BackofficeParameterClient failing = new BackofficeParameterClient((audience, scopes) -> {
            throw new IllegalStateException("signing key unavailable");
        }, props);

        assertThat(failing.fetchDomainParameter()).isEmpty();
    }

    @Test
    void the_call_carries_the_service_token_for_Backoffice() {
        client.fetchDomainParameter();

        assertThat(tokenRequest.get()).isEqualTo("backoffice-service backoffice.parameters.read");
        assertThat(authorization.get()).isEqualTo("Bearer svc-token");
    }

    @Test
    void the_incoming_request_id_is_forwarded() {
        MDC.put("requestId", "req-123");

        client.fetchDomainParameter();

        assertThat(requestId.get()).isEqualTo("req-123");
    }

    @Test
    void a_request_id_is_generated_when_there_is_none() {
        client.fetchDomainParameter();

        assertThat(requestId.get()).isNotBlank();
    }

    private static void respond(HttpExchange ex, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}

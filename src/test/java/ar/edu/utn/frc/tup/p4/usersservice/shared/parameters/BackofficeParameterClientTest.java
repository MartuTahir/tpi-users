package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The real adapter against a local HTTP server standing in for the gateway. */
class BackofficeParameterClientTest {
    private static final String ROOT = "/api/backoffice/parameters";
    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private HttpServer server;
    private BackofficeParameterClient client;
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> requestId = new AtomicReference<>();
    private final AtomicReference<String> tokenRequest = new AtomicReference<>();
    private final AtomicReference<String> rawBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext(ROOT, exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestPath.set(exchange.getRequestURI().getPath());
            requestId.set(exchange.getRequestHeaders().getFirst("X-Request-Id"));
            String body = rawBody.get();
            if (body == null) {
                body = status.get() == 200
                        ? "{\"key\":\"PAR-26\",\"value\":[\"frc.utn.edu.ar\"],\"version\":1}"
                        : "{\"status\":" + status.get() + ",\"code\":\"X\",\"message\":\"x\"}";
            }
            respond(exchange, status.get(), body);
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
                baseUrl, ROOT, "backoffice-service", "backoffice.parameters.read", "PAR-26",
                Duration.ofMillis(500));
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("orgTokenProvider", (ServiceTokenProvider) (audience, scopes, onBehalfOf, organizationId) -> {
            tokenRequest.set(audience + " " + String.join(",", scopes) + " " + onBehalfOf + " " + organizationId);
            return "org-svc-token";
        });
        return new BackofficeParameterClient(new ar.edu.utn.frc.tup.p4.usersservice.shared.security.RecordingServiceTokenProvider(),
                factory.getBeanProvider(ServiceTokenProvider.class), props);
    }

    @Test
    void a_200_returns_the_effective_domains_and_version() {
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID))
                .contains(new ParameterValue(List.of("frc.utn.edu.ar"), 1));
        assertThat(requestPath.get()).isEqualTo(ROOT + "/PAR-26/effective");
    }

    @Test
    void a_5xx_is_empty() {
        status.set(503);
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void a_missing_parameter_is_an_unrestricted_empty_policy() {
        status.set(404);
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID))
                .contains(new ParameterValue(List.of(), 0));
    }

    @Test
    void an_unreachable_gateway_is_empty() {
        server.stop(0);
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void a_200_without_value_is_an_unrestricted_empty_policy() {
        rawBody.set("{\"key\":\"PAR-26\"}");
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID)).contains(new ParameterValue(List.of(), 0));
    }

    @Test
    void an_empty_http_body_is_unusable() {
        rawBody.set("");
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID)).isEmpty();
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
    void the_domain_parameter_rejects_a_value_that_is_not_an_array_of_text() {
        rawBody.set("{\"key\":\"PAR-26\",\"value\":5,\"version\":1}");
        assertThat(client.fetchDomainParameter(ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void the_call_requests_a_token_for_the_backoffice_audience_and_organization() {
        client.fetchDomainParameter(ORGANIZATION_ID);
        assertThat(tokenRequest.get()).isEqualTo(
                "backoffice-service backoffice.parameters.read null " + ORGANIZATION_ID);
        assertThat(authorization.get()).isEqualTo("Bearer org-svc-token");
    }

    @Test
    void the_incoming_request_id_is_forwarded() {
        MDC.put("requestId", "req-123");
        client.fetchDomainParameter(ORGANIZATION_ID);
        assertThat(requestId.get()).isEqualTo("req-123");
    }

    @Test
    void a_request_id_is_generated_when_there_is_none() {
        client.fetchDomainParameter(ORGANIZATION_ID);
        assertThat(requestId.get()).isNotBlank();
    }

    private static void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}

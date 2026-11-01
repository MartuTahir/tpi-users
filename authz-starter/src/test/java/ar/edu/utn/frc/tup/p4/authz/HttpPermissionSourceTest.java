package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HttpPermissionSourceTest {
    final RestClient.Builder builder = RestClient.builder().baseUrl("http://users.test");
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final AtomicReference<String> requestedAudience = new AtomicReference<>();
    final AtomicReference<Set<String>> requestedScopes = new AtomicReference<>();
    final HttpPermissionSource source = new HttpPermissionSource(builder.build(),
            (audience, scopes, onBehalfOf, organizationId) -> {
                requestedAudience.set(audience);
                requestedScopes.set(Set.copyOf(scopes));
                return "service-token-fixture";
            }, new AuthzProperties.Headers());

    @AfterEach void cleanup() { RequestContextHolder.resetRequestAttributes(); }

    @Test void requestsAgreedEndpointWithServiceTokenAndCorrelationOnly() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
        server.expect(requestTo("http://users.test/internal/authz/users/" + USER + "/permissions"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer service-token-fixture"))
                .andExpect(header("traceparent", PARENT))
                .andExpect(header("X-Request-Id", REQUEST_ID))
                .andExpect(headerDoesNotExist("X-User-Id"))
                .andExpect(headerDoesNotExist("Cookie"))
                .andRespond(withSuccess("{\"user_id\":\"" + USER + "\",\"organization_id\":\"" + ORG
                        + "\",\"version\":17,\"permissions\":[\"" + PERMISSION + "\"]}", MediaType.APPLICATION_JSON));
        assertThat(source.load(USER)).isEqualTo(snapshot(USER));
        assertThat(requestedAudience).hasValue("users-service");
        assertThat(requestedScopes).hasValue(Set.of("users.authz.read"));
        server.verify();
    }
    @Test void gatewayRequestIdFormatIsPreserved() {
        var request = request();
        request.removeHeader("X-Request-Id");
        request.addHeader("X-Request-Id", "request-abc_123.v1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        server.expect(anything()).andExpect(header("X-Request-Id", "request-abc_123.v1"))
                .andRespond(withSuccess("{\"user_id\":\"" + USER + "\",\"version\":1,\"permissions\":[]}", MediaType.APPLICATION_JSON));
        source.load(USER);
        server.verify();
    }

    @Test void upstreamErrorsDoNotExposeBodyOrExceptionCause() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("private upstream details"));
        var thrown = catchThrowable(() -> source.load(USER));
        assertThat(thrown).isInstanceOf(UsersUnavailableException.class).hasNoCause();
        assertThat(thrown.getMessage()).doesNotContain("private");
    }
    @Test void definitiveClientErrorsRejectInsteadOfUsingStalePermissions() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.NOT_FOUND).body("private upstream details"));
        assertThatThrownBy(() -> source.load(USER)).isInstanceOf(PermissionSourceRejectedException.class).hasNoCause();
    }
    @Test void wrongUserResponseIsRejected() {
        server.expect(anything()).andRespond(withSuccess("{\"user_id\":\"" + OTHER_USER
                + "\",\"version\":1,\"permissions\":[]}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> source.load(USER)).isInstanceOf(UsersUnavailableException.class);
    }
    @Test void platformResponseAllowsNullOrganization() {
        server.expect(anything()).andRespond(withSuccess("{\"user_id\":\"" + USER
                + "\",\"organization_id\":null,\"version\":1,\"permissions\":[\"platform.organization.write\"]}", MediaType.APPLICATION_JSON));
        assertThat(source.load(USER).organizationId()).isNull();
    }

    @ParameterizedTest(name = "{0}, stale={1}") @MethodSource("failureCases")
    void httpFailurePolicyWithEmptyAndStaleCache(Failure failure, boolean saved) {
        var clock = new MutableClock();
        var cache = new PermissionCache(source, clock, new AuthzProperties.Cache());
        if (saved) { server.expect(anything()).andRespond(withSuccess(validBody(), MediaType.APPLICATION_JSON)); }
        server.expect(anything()).andRespond(failure.response());
        server.expect(anything()).andRespond(withException(new IOException("private transport details")));
        if (saved) {
            assertThat(cache.get(USER, ORG).snapshot()).isEqualTo(snapshot(USER));
            clock.advance(Duration.ofSeconds(60));
        }

        var result = cache.get(USER, ORG);
        assertThat(result.available()).isEqualTo(saved && !failure.rejected());
        assertThat(result.source()).isEqualTo(saved && !failure.rejected() ? "stale_cache" : "deny_no_source");
        assertThat(result.reasonCode()).isEqualTo(failure.rejected() ? "permission_source_rejected" : "users_unavailable");
        if (result.available()) {
            assertThat(result.snapshot()).isEqualTo(snapshot(USER));
            assertThat(result.ageSeconds()).isEqualTo(60);
        } else { assertThat(result.snapshot()).isNull(); }

        // Rejection permanently discards old grants; malformed/failed responses never renew the grace deadline.
        clock.advance(Duration.ofSeconds(300));
        var laterOutage = cache.get(USER, ORG);
        assertThat(laterOutage.available()).isFalse();
        assertThat(laterOutage.source()).isEqualTo("deny_no_source");
        assertThat(laterOutage.reasonCode()).isEqualTo(saved && !failure.rejected() ? "cache_expired" : "users_unavailable");
        server.verify();
    }

    private record Failure(String name, ResponseCreator response, boolean rejected) {
        @Override public String toString() { return name; }
    }

    static Stream<Arguments> failureCases() {
        var statuses = Stream.of(401, 403, 404, 429, 500, 503).map(code -> new Failure("HTTP " + code,
                withStatus(HttpStatus.valueOf(code)).body("private upstream details"), code < 500));
        var transport = Stream.of(
                new Failure("I/O error", withException(new IOException("private transport details")), false),
                new Failure("read timeout", withException(new SocketTimeoutException("private timeout details")), false));
        var bodies = Stream.of(
                new Failure("invalid JSON", withSuccess("{private invalid JSON", MediaType.APPLICATION_JSON), false),
                badBody("empty body", ""), badBody("null body", "null"), badBody("array body", "[]"),
                badBody("null user", validBody().replace("\"" + USER + "\"", "null")),
                badBody("missing user", validBody().replace("\"user_id\":\"" + USER + "\",", "")),
                badBody("wrong user", validBody().replace(USER.toString(), OTHER_USER.toString())),
                badBody("null permissions", validBody().replace("[\"" + PERMISSION + "\"]", "null")),
                badBody("null permission element", validBody().replace("[\"" + PERMISSION + "\"]", "[null]")),
                badBody("missing permissions", validBody().replace(",\"permissions\":[\"" + PERMISSION + "\"]", "")),
                badBody("invalid organization", validBody().replace(ORG.toString(), "invalid")),
                badBody("missing version", validBody().replace("\"version\":17,", "")));
        var versions = Stream.of("null", "-1", "\"invalid\"", "1.5", "\"17\"", "9223372036854775808")
                .map(version -> badBody("invalid version " + version, validBody().replace("\"version\":17", "\"version\":" + version)));
        return Stream.of(statuses, transport, bodies, versions).flatMap(stream -> stream)
                .flatMap(failure -> Stream.of(Arguments.of(failure, false), Arguments.of(failure, true)));
    }

    private static Failure badBody(String name, String body) {
        return new Failure(name, withSuccess(body, MediaType.APPLICATION_JSON), false);
    }

    private static String validBody() {
        return "{\"user_id\":\"" + USER + "\",\"organization_id\":\"" + ORG
                + "\",\"version\":17,\"permissions\":[\"" + PERMISSION + "\"]}";
    }
}

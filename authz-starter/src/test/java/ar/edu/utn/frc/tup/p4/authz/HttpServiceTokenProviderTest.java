package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.ORG;
import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.OTHER_ORG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpServiceTokenProviderTest {
    private static final String URL = "http://users.test/api/users/public/auth/token";
    private static final UUID ACTOR = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @Test void cachesByNormalizedAudienceAndSortedScopes() {
        Fixture fixture = new Fixture();
        String token = token("cache", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().json(request("course", "course.cohort.read course.lesson.read", null, null)))
                .andRespond(withSuccess(response(token), MediaType.APPLICATION_JSON));

        String first = fixture.provider.token("course", List.of("course.lesson.read", "course.cohort.read"), null, null);
        String second = fixture.provider.token("course", List.of("course.cohort.read", "course.lesson.read"), null, null);

        assertThat(first).isEqualTo(token);
        assertThat(second).isEqualTo(token);
        assertThat(fixture.provider.cacheSize()).isEqualTo(1);
        assertThat(fixture.meters.get("authz.service.token.cache.requests").tag("result", "cache_hit")
                .counter().count()).isEqualTo(1);
        fixture.server.verify();
    }

    @Test void organizationAndOnBehalfOfAreIndependentCacheKeyParts() {
        Fixture fixture = new Fixture();
        String first = token("org-a", fixture.clock.instant().plusSeconds(300));
        String second = token("org-b", fixture.clock.instant().plusSeconds(300));
        String third = token("actor-b", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andExpect(content().json(request("course", "course.cohort.read", ACTOR, ORG)))
                .andRespond(withSuccess(response(first), MediaType.APPLICATION_JSON));
        fixture.server.expect(requestTo(URL)).andExpect(content().json(request("course", "course.cohort.read", ACTOR, OTHER_ORG)))
                .andRespond(withSuccess(response(second), MediaType.APPLICATION_JSON));
        fixture.server.expect(requestTo(URL)).andExpect(content().json(request("course", "course.cohort.read", USER, ORG)))
                .andRespond(withSuccess(response(third), MediaType.APPLICATION_JSON));

        assertThat(fixture.provider.token("course", List.of("course.cohort.read"), ACTOR, ORG)).isEqualTo(first);
        assertThat(fixture.provider.token("course", List.of("course.cohort.read"), ACTOR, OTHER_ORG)).isEqualTo(second);
        assertThat(fixture.provider.token("course", List.of("course.cohort.read"), USER, ORG)).isEqualTo(third);
        assertThat(fixture.provider.cacheSize()).isEqualTo(3);
        fixture.server.verify();
    }

    @Test void omitsOrganizationAndDelegationFieldsWhenAbsent() {
        Fixture fixture = new Fixture();
        String token = token("legacy-wire", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"client_id":"service-client","client_secret":"private-secret","grant_type":"client_credentials",
                         "scope":"users.authz.read","audience":"users"}
                        """, true))
                .andRespond(withSuccess(response(token), MediaType.APPLICATION_JSON));

        assertThat(fixture.provider.token("users", List.of("users.authz.read"), null, null)).isEqualTo(token);
        fixture.server.verify();
    }

    @Test void refreshesAtJwtExpirationMinusThirtySeconds() {
        Fixture fixture = new Fixture();
        String first = token("first", fixture.clock.instant().plusSeconds(120));
        String second = token("second", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andRespond(withSuccess(response(first), MediaType.APPLICATION_JSON));
        fixture.server.expect(requestTo(URL)).andRespond(withSuccess(response(second), MediaType.APPLICATION_JSON));

        assertThat(fixture.provider.token("users", List.of("users.authz.read"), null, null)).isEqualTo(first);
        fixture.clock.advance(Duration.ofSeconds(89));
        assertThat(fixture.provider.token("users", List.of("users.authz.read"), null, null)).isEqualTo(first);
        fixture.clock.advance(Duration.ofSeconds(1));
        assertThat(fixture.provider.token("users", List.of("users.authz.read"), null, null)).isEqualTo(second);
        fixture.server.verify();
    }

    @Test void coalescesConcurrentMissesIntoOneTokenRequest() throws Exception {
        Fixture fixture = new Fixture();
        int callers = 8;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch requestStarted = new CountDownLatch(1);
        CountDownLatch releaseResponse = new CountDownLatch(1);
        String token = token("single-flight", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andRespond(request -> {
            requestStarted.countDown();
            try {
                if (!releaseResponse.await(5, TimeUnit.SECONDS)) { throw new IOException("Response was not released"); }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Response wait was interrupted");
            }
            return withSuccess(response(token), MediaType.APPLICATION_JSON).createResponse(request);
        });
        var executor = Executors.newFixedThreadPool(callers);
        try {
            var futures = java.util.stream.IntStream.range(0, callers).mapToObj(ignored -> executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Callers were not released"); }
                return fixture.provider.token("users", List.of("users.authz.read"), null, ORG);
            })).toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(requestStarted.await(5, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (fixture.provider.waiterCount() < callers - 1 && System.nanoTime() < deadline) { Thread.yield(); }
            assertThat(fixture.provider.waiterCount()).isEqualTo(callers - 1);
            releaseResponse.countDown();
            for (var future : futures) { assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo(token); }
        } finally {
            releaseResponse.countDown();
            executor.shutdownNow();
        }
        fixture.server.verify();
        assertThat(fixture.meters.get("authz.service.token.cache.requests").tag("result", "single_flight_wait")
                .counter().count()).isEqualTo(callers - 1);
    }

    @Test void evictsLeastRecentlyUsedEntriesAtTheConfiguredLimit() {
        Fixture fixture = new Fixture();
        fixture.properties.setCacheMaxEntries(2);
        String expiring = token("lru", fixture.clock.instant().plusSeconds(300));
        for (int i = 0; i < 4; i++) {
            fixture.server.expect(requestTo(URL)).andRespond(withSuccess(response(expiring), MediaType.APPLICATION_JSON));
        }

        fixture.provider.token("a", List.of("users.authz.read"), null, null);
        fixture.provider.token("b", List.of("users.authz.read"), null, null);
        fixture.provider.token("b", List.of("users.authz.read"), null, null);
        fixture.provider.token("c", List.of("users.authz.read"), null, null);
        fixture.provider.token("a", List.of("users.authz.read"), null, null);

        assertThat(fixture.provider.cacheSize()).isEqualTo(2);
        fixture.server.verify();
    }

    @Test void neverWritesTheReturnedTokenToLogs() {
        Fixture fixture = new Fixture();
        String token = token("private-token-marker", fixture.clock.instant().plusSeconds(300));
        fixture.server.expect(requestTo(URL)).andRespond(withSuccess(response(token), MediaType.APPLICATION_JSON));
        Logger logger = (Logger) LoggerFactory.getLogger(HttpServiceTokenProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(fixture.provider.token("users", List.of("users.authz.read"), null, null)).isEqualTo(token);
            assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(message -> message.contains(token));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        fixture.server.verify();
    }

    @Test void rejectsResponsesWithoutReadableExpirationWithoutExposingTheToken() {
        Fixture fixture = new Fixture();
        String invalid = "header.eyJzdWIiOiJub19leHAifQ.signature";
        fixture.server.expect(requestTo(URL)).andRespond(withSuccess(response(invalid), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> fixture.provider.token("users", List.of("users.authz.read"), null, null))
                .isInstanceOf(ServiceTokenUnavailableException.class)
                .hasMessage("Service token unavailable").hasNoCause();
        fixture.server.verify();
    }

    private static String request(String audience, String scope, UUID onBehalfOf, UUID organizationId) {
        String optional = (onBehalfOf == null ? "" : ",\"on_behalf_of\":\"" + onBehalfOf + "\"")
                + (organizationId == null ? "" : ",\"organization_id\":\"" + organizationId + "\"");
        return "{\"client_id\":\"service-client\",\"client_secret\":\"private-secret\","
                + "\"grant_type\":\"client_credentials\",\"scope\":\"" + scope + "\",\"audience\":\""
                + audience + "\"" + optional + "}";
    }

    private static String response(String token) {
        return "{\"access_token\":\"" + token + "\",\"token_type\":\"Bearer\",\"expires_in\":300}";
    }

    private static String token(String marker, Instant expiration) {
        String header = Base64Url.encode("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = Base64Url.encode("{\"sub\":\"" + marker + "\",\"exp\":" + expiration.getEpochSecond() + "}");
        return header + "." + payload + ".signature";
    }

    private static final class Base64Url {
        private static String encode(String value) {
            return java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static final class Fixture {
        private final RestClient.Builder builder = RestClient.builder();
        private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        private final TestFixtures.MutableClock clock = new TestFixtures.MutableClock();
        private final AuthzProperties.ServiceToken properties = properties();
        private final HttpServiceTokenProvider provider = new HttpServiceTokenProvider(
                builder.build(), properties, clock, meters);

        private static AuthzProperties.ServiceToken properties() {
            var properties = new AuthzProperties.ServiceToken();
            properties.setUrl(URL);
            properties.setClientId("service-client");
            properties.setClientSecret("private-secret");
            return properties;
        }
    }
}

package ar.edu.utn.frc.tup.p4.authz;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Client-credentials provider with a bounded per-request-key cache and single-flight refresh. */
public final class HttpServiceTokenProvider implements ServiceTokenProvider {
    private static final Logger LOG = LoggerFactory.getLogger(HttpServiceTokenProvider.class);

    private record TokenKey(String audience, List<String> scopes, UUID onBehalfOf, UUID organizationId) { }
    private record CachedToken(String value, Instant expiresAt) { }

    private final RestClient client;
    private final AuthzProperties.ServiceToken properties;
    private final Clock clock;
    private final MeterRegistry meters;
    private final Counter cacheHits;
    private final Counter cacheMisses;
    private final Counter singleFlightWaits;
    private final Counter requests;
    private final Counter failures;
    private final Map<TokenKey, CachedToken> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<TokenKey, CompletableFuture<CachedToken>> inFlight = new LinkedHashMap<>();
    private final AtomicInteger waiterCount = new AtomicInteger();

    public HttpServiceTokenProvider(RestClient client, AuthzProperties.ServiceToken properties, Clock clock,
                                   MeterRegistry meters) {
        this.client = java.util.Objects.requireNonNull(client, "client");
        this.properties = java.util.Objects.requireNonNull(properties, "properties");
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        this.meters = java.util.Objects.requireNonNull(meters, "meters");
        if (properties.getUrl() == null || properties.getUrl().isBlank()
                || properties.getClientId() == null || properties.getClientId().isBlank()
                || properties.getClientSecret() == null || properties.getClientSecret().isBlank()) {
            throw new IllegalArgumentException("Service token URL and client credentials are required");
        }
        this.cacheHits = counter("cache_hit");
        this.cacheMisses = counter("cache_miss");
        this.singleFlightWaits = counter("single_flight_wait");
        this.requests = Counter.builder("authz.service.token.issuance").register(meters);
        this.failures = Counter.builder("authz.service.token.failures").register(meters);
        Gauge.builder("authz.service.token.cache.size", this, HttpServiceTokenProvider::cacheSize)
                .register(meters);
    }

    @Override
    public String token(String audience, Collection<String> scopes, UUID onBehalfOf, UUID organizationId) {
        TokenKey key = key(audience, scopes, onBehalfOf, organizationId);
        CompletableFuture<CachedToken> flight;
        boolean leader = false;
        synchronized (cache) {
            CachedToken cached = cache.get(key);
            if (cached != null && cached.expiresAt().isAfter(clock.instant())) {
                cacheHits.increment();
                return cached.value();
            }
            if (cached != null) { cache.remove(key); }
            cacheMisses.increment();
            flight = inFlight.get(key);
            if (flight == null) {
                flight = new CompletableFuture<>();
                inFlight.put(key, flight);
                leader = true;
            }
        }
        if (!leader) {
            singleFlightWaits.increment();
            waiterCount.incrementAndGet();
            try {
                return await(flight).value();
            } finally {
                waiterCount.decrementAndGet();
            }
        }

        try {
            CachedToken fetched = requestToken(key);
            synchronized (cache) {
                if (!fetched.expiresAt().isAfter(clock.instant())) { throw new ServiceTokenUnavailableException(); }
                cache.put(key, fetched);
                evictOverflow();
                flight.complete(fetched);
                inFlight.remove(key, flight);
            }
            requests.increment();
            return fetched.value();
        } catch (RuntimeException exception) {
            failures.increment();
            LOG.warn("authz.service_token.request_failed");
            ServiceTokenUnavailableException safeFailure = new ServiceTokenUnavailableException();
            synchronized (cache) {
                flight.completeExceptionally(safeFailure);
                inFlight.remove(key, flight);
            }
            throw safeFailure;
        }
    }

    private CachedToken requestToken(TokenKey key) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", properties.getClientId());
        body.put("client_secret", properties.getClientSecret());
        body.put("grant_type", "client_credentials");
        body.put("scope", String.join(" ", key.scopes()));
        body.put("audience", key.audience());
        if (key.onBehalfOf() != null) { body.put("on_behalf_of", key.onBehalfOf().toString()); }
        if (key.organizationId() != null) { body.put("organization_id", key.organizationId().toString()); }

        Map<String, Object> response;
        try {
            response = client.post().uri(properties.getUrl()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
                    .body(new ParameterizedTypeReference<>() { });
        } catch (RuntimeException exception) {
            throw new ServiceTokenUnavailableException();
        }
        Object rawToken = response == null ? null : response.get("access_token");
        if (!(rawToken instanceof String token) || token.isBlank()) {
            throw new ServiceTokenUnavailableException();
        }
        Instant expiresAt = expiration(token).minusSeconds(30);
        if (!expiresAt.isAfter(clock.instant())) { throw new ServiceTokenUnavailableException(); }
        return new CachedToken(token, expiresAt);
    }

    private Instant expiration(String token) {
        try {
            String[] segments = token.split("\\.", -1);
            if (segments.length != 3) { throw new IllegalArgumentException(); }
            String payload = new String(Base64.getUrlDecoder().decode(segments[1]), StandardCharsets.UTF_8);
            return Instant.ofEpochSecond(topLevelExpiration(payload));
        } catch (RuntimeException exception) {
            throw new ServiceTokenUnavailableException();
        }
    }

    private long topLevelExpiration(String payload) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int index = 0; index < payload.length(); index++) {
            char current = payload.charAt(index);
            if (inString) {
                if (escaped) { escaped = false; }
                else if (current == '\\') { escaped = true; }
                else if (current == '"') { inString = false; }
                continue;
            }
            if (current == '"') {
                if (depth == 1 && payload.startsWith("\"exp\"", index)) {
                    int colon = skipWhitespace(payload, index + 5);
                    if (colon < payload.length() && payload.charAt(colon) == ':') {
                        int start = skipWhitespace(payload, colon + 1);
                        int end = start;
                        while (end < payload.length() && Character.isDigit(payload.charAt(end))) { end++; }
                        if (end == start) { throw new IllegalArgumentException(); }
                        int delimiter = skipWhitespace(payload, end);
                        if (delimiter >= payload.length()
                                || (payload.charAt(delimiter) != ',' && payload.charAt(delimiter) != '}')) {
                            throw new IllegalArgumentException();
                        }
                        return Long.parseLong(payload.substring(start, end));
                    }
                }
                inString = true;
            } else if (current == '{' || current == '[') {
                depth++;
            } else if (current == '}' || current == ']') {
                depth--;
            }
        }
        throw new IllegalArgumentException();
    }

    private int skipWhitespace(String value, int index) {
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) { index++; }
        return index;
    }

    private TokenKey key(String audience, Collection<String> scopes, UUID onBehalfOf, UUID organizationId) {
        if (audience == null || audience.isBlank() || !audience.equals(audience.trim())
                || scopes == null || scopes.isEmpty()) {
            throw new IllegalArgumentException("Audience and at least one scope are required");
        }
        TreeSet<String> normalized = new TreeSet<>();
        for (String scope : scopes) {
            if (scope == null || scope.isBlank()) { throw new IllegalArgumentException("Scopes must not be blank"); }
            normalized.add(scope.trim());
        }
        if (normalized.isEmpty()) { throw new IllegalArgumentException("At least one scope is required"); }
        return new TokenKey(audience, List.copyOf(normalized), onBehalfOf, organizationId);
    }

    private CachedToken await(CompletableFuture<CachedToken> flight) {
        try {
            return flight.join();
        } catch (CompletionException exception) {
            throw new ServiceTokenUnavailableException();
        }
    }

    private Counter counter(String result) {
        return Counter.builder("authz.service.token.cache.requests").tag("result", result).register(meters);
    }

    private void evictOverflow() {
        while (cache.size() > properties.getCacheMaxEntries()) {
            cache.remove(cache.keySet().iterator().next());
        }
    }

    public int cacheSize() {
        synchronized (cache) { return cache.size(); }
    }

    int waiterCount() { return waiterCount.get(); }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Reads and caches the effective email-domain policy separately for each organization. */
@Component
public class InstitutionalDomainsProvider {
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    private final BackofficeParameterClient client;
    private final Duration ttl;
    private final Duration staleGrace;
    private final Clock clock;
    private final Map<UUID, CacheEntry> cache = new ConcurrentHashMap<>();

    @Autowired
    public InstitutionalDomainsProvider(BackofficeParameterClient client,
            @Value("${users.backoffice.cache-ttl:PT60S}") Duration ttl,
            @Value("${users.backoffice.stale-grace:PT5M}") Duration staleGrace) {
        this(client, ttl, staleGrace, Clock.systemUTC());
    }

    public InstitutionalDomainsProvider(BackofficeParameterClient client, Duration ttl,
                                        Duration staleGrace, Clock clock) {
        this.client = client;
        this.ttl = ttl;
        this.staleGrace = staleGrace;
        this.clock = clock;
    }

    /** Returns the effective domain list, or an empty unrestricted list when Backoffice returns {@code []}.
     * @param organizationId organization whose policy is read
     * @return normalized allowed domains
     */
    public List<String> domains(UUID organizationId) {
        if (organizationId == null) {
            return List.of();
        }
        Instant now = clock.instant();
        CacheEntry current = cache.get(organizationId);
        if (current != null && Duration.between(current.fetchedAt(), now).compareTo(ttl) < 0) {
            return current.domains();
        }
        if (client != null) {
            var fetched = client.fetchDomainParameter(organizationId);
            if (fetched.isPresent()) {
                List<String> normalized = normalize(fetched.get().domains());
                CacheEntry next = new CacheEntry(normalized, now, fetched.get().version());
                cache.put(organizationId, next);
                return next.domains();
            }
        }
        if (current != null && Duration.between(current.fetchedAt(), now).compareTo(staleGrace) <= 0) {
            return current.domains();
        }
        throw ApiException.backofficeUnavailable();
    }

    private static List<String> normalize(List<String> domains) {
        if (domains == null) {
            return List.of();
        }
        return domains.stream().filter(domain -> domain != null && !domain.isBlank())
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .filter(domain -> DOMAIN.matcher(domain).matches()).distinct().sorted().toList();
    }

    private record CacheEntry(List<String> domains, Instant fetchedAt, int version) {
        private CacheEntry {
            domains = List.copyOf(domains);
        }
    }
}

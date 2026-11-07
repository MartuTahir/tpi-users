package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

/** Reads and caches the effective email-domain policy per organization. */
@Component
public class InstitutionalDomainsProvider {

    /** Logger for dropped or unusable domain entries. */
    private static final Logger LOG = LoggerFactory.getLogger(InstitutionalDomainsProvider.class);

    /** Shape of a normalized institutional domain. */
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    /** Reads the PAR-26 parameter from Backoffice. */
    private final BackofficeParameterClient client;

    /** How long a fetched list is fresh. */
    private final Duration ttl;

    /** How long a stale list may still answer while Backoffice is down. */
    private final Duration staleGrace;

    /** Clock used for every freshness comparison. */
    private final Clock clock;

    /** Last known list per organization. */
    private final Map<UUID, CacheEntry> cache = new ConcurrentHashMap<>();

    /**
     * Creates the provider with the configured freshness windows.
     *
     * @param parameterClient reads the PAR-26 parameter from Backoffice
     * @param cacheTtl how long a fetched list is fresh
     * @param grace how long a stale list may still answer
     */
    @Autowired
    public InstitutionalDomainsProvider(BackofficeParameterClient parameterClient,
            @Value("${users.backoffice.cache-ttl:PT60S}") Duration cacheTtl,
            @Value("${users.backoffice.stale-grace:PT5M}") Duration grace) {
        this(parameterClient, cacheTtl, grace, Clock.systemUTC());
    }

    /**
     * Creates the provider.
     *
     * @param parameterClient reads the PAR-26 parameter from Backoffice
     * @param cacheTtl how long a fetched list is fresh
     * @param grace how long a stale list may still answer
     * @param sourceClock clock used for every freshness comparison
     */
    public InstitutionalDomainsProvider(BackofficeParameterClient parameterClient, Duration cacheTtl,
                                        Duration grace, Clock sourceClock) {
        this.client = parameterClient;
        this.ttl = cacheTtl;
        this.staleGrace = grace;
        this.clock = sourceClock;
    }

    /** Returns the effective domain list; empty means unrestricted.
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
            if (fetched.isPresent() && isUsable(organizationId, fetched.get().domains())) {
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

    /**
     * Logs the entries that normalization drops so a misconfigured value is visible.
     *
     * @param organizationId organization whose value is checked
     * @param raw domains as configured
     * @return always true: invalid entries are ignored, as before
     */
    private static boolean isUsable(UUID organizationId, List<String> raw) {
        int normalized = normalize(raw).size();
        int provided = raw == null ? 0 : (int) raw.stream().filter(d -> d != null && !d.isBlank()).count();
        if (provided > normalized) {
            LOG.warn("Institutional domains dropped as invalid: organization={} provided={} valid={}",
                    organizationId, provided, normalized);
        }
        return true;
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

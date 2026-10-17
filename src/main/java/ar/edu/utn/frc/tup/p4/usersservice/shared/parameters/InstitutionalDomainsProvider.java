package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Single source of truth for the institutional email domains. Seeded from the
 * launch property {@code users.registration.allowed-domains}, then overlaid
 * only with values read from the Backoffice parameter, never from an event.
 * The seed is a bootstrap only: the parameter wins when it is known.
 */
@Component
public class InstitutionalDomainsProvider {

    /** Logs ignored values by count and version; never the domains. */
    private static final Logger LOG = LoggerFactory.getLogger(InstitutionalDomainsProvider.class);

    /** Two or more lowercase labels and an alphabetic top-level label. */
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    /** Domains configured at launch, before the parameter is fetched. */
    private final List<String> seed;

    /** Current normalized domains; starts as the seed. */
    private volatile List<String> currentDomains;

    /** Version of the value currently applied; 0 means the seed only. */
    private volatile int currentVersion;

    /** A lower read waiting for a matching read to confirm it. */
    private LowerRead pending = LowerRead.NONE;

    /**
     * @param properties launch configuration holding the seed domains
     */
    public InstitutionalDomainsProvider(RegistrationProperties properties) {
        this.seed = normalize(properties.allowedDomains());
        this.currentDomains = seed;
        this.currentVersion = 0;
    }

    /**
     * @return the current institutional domains, normalized and immutable
     */
    public List<String> domains() {
        return currentDomains;
    }

    /**
     * @return the version of the value currently applied
     */
    public int version() {
        return currentVersion;
    }

    /**
     * Aligns the cache with Backoffice. A lower version (a raced read or a reset
     * Backoffice) applies only when the next read answers the same value.
     *
     * @param fetchedDomains the domains Backoffice answered
     * @param fetchedVersion the version Backoffice answered
     * @return whether a lower read is now waiting for a confirming read
     */
    public synchronized boolean reconcile(List<String> fetchedDomains, int fetchedVersion) {
        List<String> normalized = normalize(fetchedDomains);
        if (normalized.isEmpty()) {
            LOG.warn("INSTITUTIONAL_DOMAINS_VALUE_IGNORED reason=no-valid-domain version={}", fetchedVersion);
            return false;
        }
        LowerRead read = new LowerRead(fetchedVersion, normalized);
        if (fetchedVersion < currentVersion && !read.equals(pending)) {
            pending = read;
            return true;
        }
        if (fetchedVersion != currentVersion || !normalized.equals(currentDomains)) {
            this.currentDomains = normalized;
            this.currentVersion = fetchedVersion;
        }
        pending = LowerRead.NONE;
        return false;
    }

    /**
     * Lowercases, trims and strips a leading {@code @} from every domain, then
     * keeps only syntactically valid domains, so a bare suffix such as
     * {@code com} can never make a whole top-level domain institutional.
     *
     * @param domains the raw domains to normalize
     * @return the normalized valid domains, never null
     */
    private static List<String> normalize(List<String> domains) {
        if (domains == null) {
            return List.of();
        }
        List<String> candidates = domains.stream()
                .filter(domain -> domain != null && !domain.isBlank())
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .toList();
        List<String> valid = candidates.stream().filter(domain -> DOMAIN.matcher(domain).matches()).toList();
        if (valid.size() < candidates.size()) {
            LOG.warn("INSTITUTIONAL_DOMAINS_INVALID_ENTRIES dropped={}", candidates.size() - valid.size());
        }
        return valid;
    }

    /**
     * A read whose version is lower than the applied one.
     *
     * @param version the version Backoffice answered
     * @param domains the normalized domains Backoffice answered
     */
    private record LowerRead(int version, List<String> domains) {

        /** No lower read is waiting; never equal to a real read. */
        static final LowerRead NONE = new LowerRead(-1, List.of());
    }
}

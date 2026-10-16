package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Single source of truth for the institutional email domains. Seeded from the
 * launch property {@code users.registration.allowed-domains}, then overlaid
 * from the Backoffice parameter once it is fetched or changed. The seed is a
 * bootstrap only: the parameter wins when it is known.
 */
@Component
public class InstitutionalDomainsProvider {

    /** Domains configured at launch, before the parameter is fetched. */
    private final List<String> seed;

    /** Current normalized domains; starts as the seed. */
    private volatile List<String> currentDomains;

    /** Version of the value currently applied; 0 means the seed only. */
    private volatile int currentVersion;

    /** The previous reconcile read a version lower than the applied one. */
    private boolean lowerVersionSeen;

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
     * Applies a newer value. Older or equal versions are ignored, and an empty
     * value never replaces the current one, so a stale, redelivered or
     * malformed event cannot roll the cache back or disable registration.
     *
     * @param nextDomains the new domains
     * @param nextVersion the version they belong to
     */
    public synchronized void refresh(List<String> nextDomains, int nextVersion) {
        if (nextVersion <= currentVersion) {
            return;
        }
        List<String> normalized = normalize(nextDomains);
        if (normalized.isEmpty()) {
            return;
        }
        apply(normalized, nextVersion);
    }

    /**
     * Aligns the cache with Backoffice, the source of truth. A lower version
     * (a read that raced an event, or a reset Backoffice) applies only when
     * the next read confirms it, so a race heals and a reset never sticks.
     *
     * @param fetchedDomains the domains Backoffice answered
     * @param fetchedVersion the version Backoffice answered
     */
    public synchronized void reconcile(List<String> fetchedDomains, int fetchedVersion) {
        List<String> normalized = normalize(fetchedDomains);
        if (normalized.isEmpty()) {
            return;
        }
        if (fetchedVersion < currentVersion && !lowerVersionSeen) {
            lowerVersionSeen = true;
            return;
        }
        if (fetchedVersion != currentVersion || !normalized.equals(currentDomains)) {
            apply(normalized, fetchedVersion);
        }
        lowerVersionSeen = false;
    }

    private void apply(List<String> normalized, int version) {
        this.currentDomains = normalized;
        this.currentVersion = version;
        this.lowerVersionSeen = false;
    }

    /**
     * Lowercases, trims and strips a leading {@code @} from every domain,
     * dropping nulls and blanks.
     *
     * @param domains the raw domains to normalize
     * @return the normalized domains, never null
     */
    private static List<String> normalize(List<String> domains) {
        if (domains == null) {
            return List.of();
        }
        return domains.stream()
                .filter(domain -> domain != null && !domain.isBlank())
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .toList();
    }
}

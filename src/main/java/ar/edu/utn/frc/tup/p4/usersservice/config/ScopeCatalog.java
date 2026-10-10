package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Configuration-backed catalogue of service scopes that can be issued over
 * HTTP. It stays closed: it is only what {@code USERS_SCOPE_CATALOG} declares,
 * so onboarding a micro no longer needs a code change.
 */
@ConfigurationProperties(prefix = "users.scopes")
public final class ScopeCatalog {

    /** Property the catalogue is bound to, named in every startup error. */
    private static final String PROPERTY = "users.scopes.catalog";

    /** Issuable scope to the audience that owns it. */
    private final Map<String, String> scopes;

    /**
     * Creates the catalogue from its configuration. A malformed or empty
     * catalogue fails the startup; it is a configuration error, not a state
     * to survive at runtime.
     *
     * @param catalog comma separated {@code scope:audience} entries
     */
    @ConstructorBinding
    public ScopeCatalog(String catalog) {
        this.scopes = parse(catalog);
    }

    private static Map<String, String> parse(String catalog) {
        if (catalog == null || catalog.isBlank()) {
            throw new IllegalArgumentException(
                    PROPERTY + " must declare at least one scope:audience entry");
        }
        Map<String, String> scopes = new LinkedHashMap<>();
        for (String rawEntry : catalog.split(",", -1)) {
            String entry = rawEntry.trim();
            // The audience never contains a colon but a scope may
            // (users:directory:search), so the separator is the LAST one.
            int separator = entry.lastIndexOf(':');
            if (separator <= 0 || separator == entry.length() - 1) {
                throw new IllegalArgumentException(
                        PROPERTY + " entry '" + rawEntry + "' is not scope:audience");
            }
            String scope = entry.substring(0, separator).trim();
            String audience = entry.substring(separator + 1).trim();
            if (scope.isEmpty() || audience.isEmpty()) {
                throw new IllegalArgumentException(
                        PROPERTY + " entry '" + rawEntry + "' has an empty scope or audience");
            }
            if (scopes.putIfAbsent(scope, audience) != null) {
                throw new IllegalArgumentException(
                        PROPERTY + " declares scope '" + scope + "' more than once");
            }
        }
        return Map.copyOf(scopes);
    }

    /**
     * Tells whether a scope can be issued over HTTP.
     *
     * @param scope the scope to check
     * @return {@code true} when the scope is in the catalogue
     */
    public boolean isIssuable(String scope) {
        return scopes.containsKey(scope);
    }

    /**
     * Returns the audience that owns the scope.
     *
     * @param scope the scope to resolve
     * @return the service audience of the scope, or {@code null} when unknown
     */
    public String audienceFor(String scope) {
        return scopes.get(scope);
    }

    /**
     * Lists every scope that can be issued over HTTP.
     *
     * @return the issuable scope names
     */
    public Set<String> issuableScopes() {
        return scopes.keySet();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import java.util.Map;
import java.util.Set;

/** Closed catalogue of service scopes that can be issued over HTTP. */
public final class ScopeCatalog {

    /** Issuable scope to the audience that owns it. */
    private static final Map<String, String> ISSUABLE_SCOPES = Map.of(
            "users.profile.read", "users-service",
            "market.catalog.read", "market-service");

    private ScopeCatalog() {
    }

    /**
     * Tells whether a scope can be issued over HTTP.
     *
     * @param scope the scope to check
     * @return {@code true} when the scope is in the catalogue
     */
    public static boolean isIssuable(String scope) {
        return ISSUABLE_SCOPES.containsKey(scope);
    }

    /**
     * Returns the audience that owns the scope.
     *
     * @param scope the scope to resolve
     * @return the service audience of the scope, or {@code null} when unknown
     */
    public static String audienceFor(String scope) {
        return ISSUABLE_SCOPES.get(scope);
    }

    /**
     * Lists every scope that can be issued over HTTP.
     *
     * @return the issuable scope names
     */
    public static Set<String> issuableScopes() {
        return ISSUABLE_SCOPES.keySet();
    }
}

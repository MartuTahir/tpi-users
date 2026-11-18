package ar.edu.utn.frc.tup.p4.usersservice.auth.tokens;

import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Closed catalogue of the scopes an agent token can carry. It is deliberately not part of
 * the service-scope catalogue: that one is what {@code /public/auth/token} may issue to
 * service clients, and agent scopes must never be reachable that way.
 */
@SuppressWarnings("PMD.CommentSize")
public final class AgentScopes {

    /** Read-only routes of the agent allowlist. */
    public static final String READ = "agent.read";

    /** Draft-only writes. */
    public static final String DRAFT = "agent.draft";

    /** Static rubric writes; off unless {@code users.agent.rubric-write-enabled} is true. */
    public static final String RUBRIC_WRITE = "agent.rubric.write";

    /** Every scope the system knows. */
    public static final Set<String> ALL = Set.of(READ, DRAFT, RUBRIC_WRITE);

    /** Audience of every agent JWT: the gateway, never a service. */
    public static final String AUDIENCE = "api-gateway";

    private AgentScopes() {
    }

    /**
     * Sorts scopes into the order they are stored and signed in.
     *
     * @param scopes scopes in any order
     * @return the same scopes, sorted
     */
    public static SortedSet<String> sorted(Set<String> scopes) {
        return new TreeSet<>(scopes);
    }

    /**
     * Joins scopes the way the {@code scope} claim and the column carry them.
     *
     * @param scopes scopes in any order
     * @return the sorted scopes separated by one space
     */
    public static String join(Set<String> scopes) {
        return String.join(" ", sorted(scopes));
    }

    /**
     * Splits a stored or signed scope string.
     *
     * @param joined scopes separated by spaces
     * @return the scopes, sorted
     */
    public static SortedSet<String> split(String joined) {
        SortedSet<String> scopes = new TreeSet<>();
        for (String scope : joined.split(" ")) {
            if (!scope.isBlank()) {
                scopes.add(scope);
            }
        }
        return scopes;
    }
}

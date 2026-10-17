package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.MultiValueMap;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Fixed filters shared by request pages and whole-dataset summary counts. */
public final class RequestQuery {
    /** Status attribute and public key. */
    private static final String STATUS = "status";
    /** Creation timestamp attribute. */
    private static final String CREATED = "createdAt";
    /** Deadline attribute. */
    private static final String EXPIRES = "expiresAt";
    /** Resolution timestamp attribute. */
    private static final String RESOLVED = "resolvedAt";
    /** Requester identifier attribute and key. */
    private static final String REQUESTER = "requestedBy";
    /** Filter-only allowlist. */
    private static final Set<String> FILTERS = Set.of("email", STATUS, REQUESTER, "createdFrom", "createdTo",
            "expiresFrom", "expiresTo", "resolvedFrom", "resolvedTo");
    /** Public order keys mapped to fixed entity attributes. */
    private static final Map<String, List<String>> SORTS = Map.of(CREATED, List.of(CREATED), "email", List.of("requestedEmail"),
            STATUS, List.of(STATUS), EXPIRES, List.of(EXPIRES), RESOLVED, List.of(RESOLVED));

    private RequestQuery() { }

    /**
     * @param parameters client filters
     * @param paged whether paging and ordering are allowed
     * @return validated input with the route-specific allowlist
     */
    public static QueryParameters input(MultiValueMap<String, String> parameters, boolean paged) {
        Set<String> keys = new HashSet<>(FILTERS);
        if (paged) {
            keys.addAll(Set.of("page", "size", "sort", "direction"));
        }
        return new QueryParameters(parameters, keys);
    }

    /**
     * @param input validated query input
     * @param sizes configured sizes
     * @return deterministic bounded request page
     */
    public static PageRequest page(QueryParameters input, QueryPaging.Sizes sizes) {
        return QueryPaging.page(input, sizes, SORTS, "createdAt");
    }

    /**
     * @param input validated query input
     * @return AND of all filters, using only persisted states
     */
    public static Specification<WhitelistRequest> predicate(QueryParameters input) {
        List<RequestStatus> statuses = input.categories(STATUS, RequestStatus.class);
        UUID requester = parseRequester(input.scalar(REQUESTER));
        return CollectionPredicates.<WhitelistRequest>contains("requestedEmail", input.text("email", QueryParameters.EMAIL_LENGTH))
                .and((root, query, cb) -> statuses.isEmpty() ? cb.conjunction() : root.get(STATUS).in(statuses))
                .and((root, query, cb) -> requester == null ? cb.conjunction() : cb.equal(root.get(REQUESTER), requester))
                .and(CollectionPredicates.between(CREATED, input.range("createdFrom", "createdTo")))
                .and(CollectionPredicates.between(EXPIRES, input.range("expiresFrom", "expiresTo")))
                .and(CollectionPredicates.between(RESOLVED, input.range("resolvedFrom", "resolvedTo")));
    }

    private static UUID parseRequester(String value) {
        if (value == null) {
            return null;
        }
        try {
            UUID parsed = UUID.fromString(value);
            if (!parsed.toString().equalsIgnoreCase(value)) {
                throw QueryParameters.invalid(REQUESTER);
            }
            return parsed;
        } catch (IllegalArgumentException failure) {
            throw QueryParameters.invalid(REQUESTER, failure);
        }
    }
}

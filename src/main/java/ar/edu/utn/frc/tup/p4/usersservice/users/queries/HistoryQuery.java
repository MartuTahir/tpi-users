package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * @param predicate own active history with reviewed filters
 * @param page fixed newest-first database page
 */
public record HistoryQuery(Specification<LoginHistory> predicate, PageRequest page) {
    /** New keys that opt into strict parsing on the existing endpoint. */
    public static final Set<String> FILTER_KEYS = Set.of("loggedFrom", "loggedTo", "country", "city");
    /** Location attribute and public parameter. */
    private static final String COUNTRY = "country";
    /** City attribute and public parameter. */
    private static final String CITY = "city";
    /** Stored location length. */
    private static final int CITY_LENGTH = 100;
    /** Legacy page size. */
    private static final int DEFAULT_SIZE = 10;
    /** Allowed filters; ordering is deliberately fixed. */
    private static final Set<String> KEYS = Set.of("page", "size", "loggedFrom", "loggedTo", COUNTRY, CITY);
    /** Valid ISO alpha-2 values, independent of the browser locale. */
    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    /**
     * @param parameters reviewed query parameters
     * @param owner authenticated caller, never supplied as a query parameter
     * @return database query for the caller's own history
     */
    public static HistoryQuery from(MultiValueMap<String, String> parameters, UUID owner) {
        QueryParameters input = new QueryParameters(parameters, KEYS);
        String country = input.text(COUNTRY, 2);
        String normalized = country == null ? null : country.toUpperCase(Locale.ROOT);
        if (normalized != null && !COUNTRIES.contains(normalized)) {
            throw QueryParameters.invalid(COUNTRY);
        }
        Specification<LoginHistory> predicate = CollectionPredicates.<LoginHistory>active()
                .and((root, query, cb) -> cb.equal(root.get("userId"), owner))
                .and(CollectionPredicates.between("loggedInAt", input.range("loggedFrom", "loggedTo")))
                .and(CollectionPredicates.contains(CITY, input.text(CITY, CITY_LENGTH)));
        if (normalized != null) {
            predicate = predicate.and((root, query, cb) -> cb.equal(root.get(COUNTRY), normalized));
        }
        return new HistoryQuery(predicate, QueryPaging.page(input,
                new QueryPaging.Sizes(DEFAULT_SIZE, QueryParameters.MAX_SIZE), Map.of("loggedInAt", List.of("loggedInAt"))));
    }
}

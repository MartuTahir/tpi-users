package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @param predicate filtered visible collection
 * @param page database page and reviewed ordering
 */
public record WhitelistQuery(Specification<EmailWhitelist> predicate, PageRequest page) {
    /** New keys that opt into strict parsing on the existing endpoint. */
    public static final Set<String> FILTER_KEYS = Set.of("email", "createdFrom", "createdTo", "sort", "direction");
    /** Legacy default size. */
    private static final int DEFAULT_SIZE = 10;
    /** Email parameter and entity attribute. */
    private static final String EMAIL = "email";
    /** Explicit public query keys. */
    private static final Set<String> KEYS = Set.of("page", "size", "sort", "direction", EMAIL, "createdFrom", "createdTo");
    /** Reviewed public sort mapping. */
    private static final Map<String, List<String>> SORTS = Map.of("createdAt", List.of("createdAt"), EMAIL, List.of(EMAIL));

    /**
     * @param parameters client parameters
     * @param actorRole persisted role under the unchanged whitelist policy
     * @return database query including existing visibility
     */
    public static WhitelistQuery from(MultiValueMap<String, String> parameters, Role actorRole) {
        QueryParameters input = new QueryParameters(parameters, KEYS);
        Specification<EmailWhitelist> predicate = CollectionPredicates.<EmailWhitelist>active()
                .and(CollectionPredicates.contains(EMAIL, input.text(EMAIL, QueryParameters.EMAIL_LENGTH)))
                .and(CollectionPredicates.between("createdAt", input.range("createdFrom", "createdTo")));
        if (actorRole != Role.ADMIN) {
            predicate = predicate.and((root, query, cb) -> root.get("role").in(Role.GESTOR, Role.PROFESSOR));
        }
        return new WhitelistQuery(predicate, QueryPaging.page(input, new QueryPaging.Sizes(DEFAULT_SIZE, QueryParameters.MAX_SIZE), SORTS));
    }
}

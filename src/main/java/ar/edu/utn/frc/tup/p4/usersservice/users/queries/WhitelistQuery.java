package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * @param predicate filtered visible collection
 * @param page database page and reviewed ordering
 */
public record WhitelistQuery(Specification<EmailWhitelist> predicate, PageRequest page) {
    /** New keys that opt into strict parsing on the existing endpoint. */
    public static final Set<String> FILTER_KEYS = Set.of("email", "role", "createdFrom", "createdTo", "sort", "direction");
    /** Email parameter and entity attribute. */
    private static final String EMAIL = "email";
    /** Role parameter and entity attribute. */
    private static final String ROLE = "role";
    /** Timestamp attribute and default sort key. */
    private static final String CREATED = "createdAt";
    /** Explicit public query keys. */
    private static final Set<String> KEYS = Set.of("page", "size", "sort", "direction", EMAIL, ROLE, "createdFrom", "createdTo");
    /** Reviewed public sort mapping. */
    private static final Map<String, List<String>> SORTS = Map.of(CREATED, List.of(CREATED), EMAIL, List.of(EMAIL));

    /**
     * @param parameters client parameters
     * @param actorRole persisted role under the unchanged whitelist policy
     * @return database query including existing visibility
     */
    public static WhitelistQuery from(MultiValueMap<String, String> parameters, Role actorRole) {
        return from(parameters, null, actorRole == Role.ADMIN);
    }

    /**
     * @param parameters client parameters
     * @param organizationId trusted organization scope, or null for platform rows
     * @param includeEveryRole whether the actor can see administrator entries
     * @return database query including organization and permission visibility
     */
    public static WhitelistQuery from(MultiValueMap<String, String> parameters, UUID organizationId,
                                      boolean includeEveryRole) {
        QueryParameters input = new QueryParameters(parameters, KEYS);
        Specification<EmailWhitelist> predicate = CollectionPredicates.<EmailWhitelist>active()
                .and(CollectionPredicates.contains(EMAIL, input.text(EMAIL, QueryParameters.EMAIL_LENGTH)))
                .and(CollectionPredicates.oneOf(ROLE, input.categories(ROLE, Role.class)))
                .and(CollectionPredicates.between(CREATED, input.range("createdFrom", "createdTo")))
                .and((root, query, cb) -> organizationId == null
                        ? cb.isNull(root.get("organizationId"))
                        : cb.equal(root.get("organizationId"), organizationId));
        if (!includeEveryRole) {
            predicate = predicate.and((root, query, cb) -> root.get("role").in(Role.GESTOR, Role.PROFESSOR));
        }
        return new WhitelistQuery(predicate, QueryPaging.page(input, QueryPaging.LEGACY_SIZES, SORTS, CREATED));
    }
}

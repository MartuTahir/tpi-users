package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * @param predicate existing directory visibility combined with filters
 * @param page bounded page
 */
public record DirectoryQuery(Specification<User> predicate, PageRequest page) {
    /** Maximum search phrase length. */
    private static final int SEARCH_LENGTH = 200;
    /** Public legajo bound. */
    private static final int LEGAJO_LENGTH = 20;
    /** Creation timestamp attribute. */
    private static final String CREATED = "createdAt";
    /** Email sort and entity attribute. */
    private static final String EMAIL = "email";
    /** Public status filter and sort. */
    private static final String STATUS = "status";
    /** Public role filter, sort and entity attribute. */
    private static final String ROLE = "role";
    /** Explicit public query keys. */
    private static final Set<String> KEYS = Set.of("page", "size", "q", STATUS, ROLE, "legajo", "createdFrom", "createdTo",
            "sort", "direction");
    /** Public ordering mappings. */
    private static final Map<String, List<String>> SORTS = Map.of(CREATED, List.of(CREATED), EMAIL, List.of(EMAIL),
            "name", List.of("firstNames", "lastNames"), STATUS, List.of("accountStatus"), ROLE, List.of(ROLE));

    /**
     * @param parameters client input
     * @param role persisted caller role
     * @param sizes configured bounds
     * @return filtered visible directory query
     */
    public static DirectoryQuery from(MultiValueMap<String, String> parameters, Role role, QueryPaging.Sizes sizes) {
        Specification<User> predicate = visible(role);
        return from(parameters, predicate, sizes);
    }

    /** Builds a tenant-scoped directory from effective permission scope. */
    public static DirectoryQuery from(MultiValueMap<String, String> parameters, UUID organizationId,
                                      boolean managesEveryRole, QueryPaging.Sizes sizes) {
        Specification<User> predicate = ((Specification<User>) (root, query, cb) -> cb.conjunction())
                .and((root, query, cb) -> organizationId == null
                        ? cb.isNull(root.get("organizationId"))
                        : cb.equal(root.get("organizationId"), organizationId));
        if (!managesEveryRole) {
            predicate = predicate.and((root, query, cb) -> root.get(ROLE).in(Role.GESTOR, Role.PROFESSOR));
        }
        return from(parameters, predicate, sizes);
    }

    private static DirectoryQuery from(MultiValueMap<String, String> parameters,
                                       Specification<User> predicate, QueryPaging.Sizes sizes) {
        QueryParameters input = new QueryParameters(parameters, KEYS);
        String phrase = input.text("q", SEARCH_LENGTH);
        String legajo = input.text("legajo", LEGAJO_LENGTH);
        List<AccountStatus> statuses = input.categories(STATUS, AccountStatus.class);
        List<Role> requestedRoles = input.categories(ROLE, Role.class);
        // Role is ANDed with visibility: it only narrows.
        Specification<User> filtered = predicate.and(notDeleted(statuses)).and(search(phrase))
                .and((root, query, cb) -> legajo == null ? cb.conjunction() : cb.equal(root.get("legajo"), legajo))
                .and(CollectionPredicates.oneOf("accountStatus", statuses))
                .and(CollectionPredicates.oneOf(ROLE, requestedRoles))
                .and(CollectionPredicates.between(CREATED, input.range("createdFrom", "createdTo")));
        return new DirectoryQuery(filtered, QueryPaging.page(input, sizes, SORTS, CREATED));
    }

    private static Specification<User> visible(Role role) {
        Specification<User> predicate = (root, query, cb) -> cb.conjunction();
        return switch (role) {
            case ADMIN -> predicate;
            case GESTOR, PROFESSOR -> predicate.and((root, query, cb) -> root.get(ROLE).in(Role.GESTOR, Role.PROFESSOR));
            default -> throw ApiException.accessDenied();
        };
    }

    // Deactivated accounts are soft-deleted: they only show when the status filter asks for them.
    private static Specification<User> notDeleted(List<AccountStatus> statuses) {
        if (statuses.contains(AccountStatus.DEACTIVATED)) {
            return (root, query, cb) -> cb.or(cb.isNull(root.get("deletedAt")),
                    cb.equal(root.get("accountStatus"), AccountStatus.DEACTIVATED));
        }
        return CollectionPredicates.active();
    }

    private static Specification<User> search(String phrase) {
        return (root, query, cb) -> phrase == null ? cb.conjunction() : cb.or(
                cb.like(root.get(EMAIL), CollectionPredicates.pattern(phrase), '!'),
                cb.like(cb.concat(cb.concat(cb.coalesce(root.get("firstNames"), ""), " "), cb.coalesce(root.get("lastNames"), "")),
                        CollectionPredicates.pattern(phrase), '!'));
    }
}

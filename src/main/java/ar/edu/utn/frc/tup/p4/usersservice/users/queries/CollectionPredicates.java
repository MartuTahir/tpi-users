package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import org.springframework.data.jpa.domain.Specification;

import java.util.List;

/** Reusable predicates invoked only with repository-owned field names. */
public final class CollectionPredicates {
    /** Literal LIKE escape character, independent of MySQL backslash mode. */
    private static final char ESCAPE = '!';

    private CollectionPredicates() {
        // Static typed query helpers only.
    }

    /**
     * @param <T> entity type
     * @return active-row predicate
     */
    public static <T> Specification<T> active() {
        return (root, query, cb) -> cb.isNull(root.get("deletedAt"));
    }

    /**
     * @param text normalized literal
     * @return escaped contains pattern
     */
    public static String pattern(String text) {
        return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /**
     * @param <T> entity type
     * @param field reviewed entity attribute
     * @param text literal or null
     * @return contains predicate, unrestricted for absent text
     */
    public static <T> Specification<T> contains(String field, String text) {
        return (root, query, cb) -> text == null ? cb.conjunction() : cb.like(root.get(field), pattern(text), ESCAPE);
    }

    /**
     * @param <T> entity type
     * @param field reviewed entity attribute
     * @param selected accepted values
     * @return membership predicate, unrestricted when nothing is selected
     */
    public static <T> Specification<T> oneOf(String field, List<?> selected) {
        return (root, query, cb) -> selected.isEmpty() ? cb.conjunction() : root.get(field).in(selected);
    }

    /**
     * @param <T> entity type
     * @param field reviewed timestamp attribute
     * @param range validated bounds
     * @return semi-open range predicate
     */
    public static <T> Specification<T> between(String field, QueryParameters.DateRange range) {
        return (root, query, cb) -> cb.and(
                range.from() == null ? cb.conjunction() : cb.greaterThanOrEqualTo(root.get(field), range.from()),
                range.to() == null ? cb.conjunction() : cb.lessThan(root.get(field), range.to()));
    }
}

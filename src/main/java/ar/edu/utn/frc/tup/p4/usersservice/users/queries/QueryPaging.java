package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/** Bounded database paging with reviewed ordering and stable ties. */
public final class QueryPaging {
    /** Legacy HTTP default, independent of new-route configuration. */
    public static final String LEGACY_DEFAULT_SIZE_PARAMETER = "10";
    /** Legacy database default from the same HTTP contract. */
    public static final int LEGACY_DEFAULT_SIZE = Integer.parseInt(LEGACY_DEFAULT_SIZE_PARAMETER);
    /** Historical legacy limits, independent of new-route configuration. */
    public static final Sizes LEGACY_SIZES = new Sizes(LEGACY_DEFAULT_SIZE, QueryParameters.MAX_SIZE);
    /** Cost heuristic, not a public cap: count first only for million-row offsets. */
    private static final long COUNT_PREFLIGHT_OFFSET = 1_000_000L;

    private QueryPaging() {
        // Static page validation only.
    }

    /**
     * @param input validated client keys
     * @param defaults default and maximum sizes
     * @param sorts reviewed public-to-property mappings
     * @param defaultSortKey explicit endpoint default, present in the mappings
     * @return bounded page request with an ID tie breaker
     */
    public static PageRequest page(QueryParameters input, Sizes defaults, Map<String, List<String>> sorts, String defaultSortKey) {
        if (!sorts.containsKey(defaultSortKey)) {
            throw new IllegalArgumentException("Default sort key must be allowed.");
        }
        int page = input.integer("page", 0);
        int size = input.integer("size", defaults.defaultSize());
        if (size < 1 || size > defaults.maximumSize()) {
            throw QueryParameters.invalid("size");
        }
        if (page < 0 || (long) page * size > Integer.MAX_VALUE) {
            throw QueryParameters.invalid("page");
        }
        String key = input.scalar("sort");
        List<String> fields = sorts.get(key == null ? defaultSortKey : key);
        if (fields == null) {
            throw QueryParameters.invalid("sort");
        }
        Sort.Direction order = direction(input.scalar("direction"));
        Sort sort = Sort.by(fields.stream().map(field -> new Sort.Order(order, field)).toList()).and(Sort.by(order, "id"));
        return PageRequest.of(page, size, sort);
    }

    private static Sort.Direction direction(String direction) {
        try {
            return direction == null ? Sort.Direction.DESC : Sort.Direction.valueOf(direction.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw QueryParameters.invalid("direction", failure);
        }
    }

    /**
     * Avoid an impossible deep content query on additive routes, without another
     * COUNT on ordinary pages or rejecting an actually populated deep page.
     * @param page validated additive-route page
     * @param filteredCount count with exactly the content visibility and filters
     */
    public static void preflight(PageRequest page, LongSupplier filteredCount) {
        if (page.getOffset() >= COUNT_PREFLIGHT_OFFSET && page.getOffset() >= filteredCount.getAsLong()) {
            throw ApiException.validation("Requested page is out of range.");
        }
    }

    /** @param result filtered database page */
    public static void requireInRange(Page<?> result) {
        if (result.getNumber() > 0 && result.getNumber() >= result.getTotalPages()) {
            throw ApiException.validation("Requested page is out of range.");
        }
    }

    /**
     * @param defaultSize fallback size
     * @param maximumSize configured upper bound
     */
    public record Sizes(int defaultSize, int maximumSize) { }
}

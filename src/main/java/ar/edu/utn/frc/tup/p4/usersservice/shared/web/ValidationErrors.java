package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Builds the {@code errors[]} items of a problem body.
 *
 * <p>An item is {@code {field, code, params}}. The code comes from the
 * constraint that failed; the value the caller sent is only measured (to tell
 * "too short" from "too long"), never copied into the item.
 */
// The Javadoc of fromConstraint() lists one @param per input, over the CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
final class ValidationErrors {

    /** Name of the {@code params} entry holding a lower bound. */
    private static final String MIN = "min";

    /** Name of the {@code params} entry holding an upper bound. */
    private static final String MAX = "max";

    /** Name of the {@code params} entry telling what a length is counted in. */
    private static final String UNIT = "unit";

    /** Constraints meaning "a value must be present". */
    private static final Set<String> REQUIRED_CONSTRAINTS = Set.of("NotBlank", "NotNull", "NotEmpty");

    /** Constraints meaning "the text has the wrong shape". */
    private static final Set<String> FORMAT_CONSTRAINTS = Set.of("Email", "Pattern");

    /** Constraints that bound a length or a size. */
    private static final Set<String> SIZE_CONSTRAINTS = Set.of("Size", "Length");

    /** Constraints that bound a number from below, with the bound in {@code value}. */
    private static final Set<String> LOWER_BOUND_CONSTRAINTS = Set.of("Min", "DecimalMin");

    /** Constraints that bound a number from above, with the bound in {@code value}. */
    private static final Set<String> UPPER_BOUND_CONSTRAINTS = Set.of("Max", "DecimalMax");

    /** Constraints that bound a number from both sides, with {@code min} and {@code max}. */
    private static final Set<String> BOTH_BOUNDS_CONSTRAINTS = Set.of("Range");

    /** Constraints meaning "the number is out of its range" that carry no bound to report. */
    private static final Set<String> SIGN_CONSTRAINTS = Set.of(
            "Positive", "PositiveOrZero", "Negative", "NegativeOrZero");

    private ValidationErrors() { }

    /**
     * @param field wire name of the invalid field, {@code null} when none applies
     * @param code the code of the failure
     * @param params named variables of the failure
     * @return one {@code errors[]} item
     */
    static Map<String, Object> item(String field, UsersErrorCode code, Map<String, Object> params) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("field", field);
        item.put("code", code.name());
        item.put("params", params);
        return item;
    }

    /**
     * Maps a failed Bean Validation constraint to an item.
     *
     * @param field wire name of the invalid field
     * @param constraint simple name of the constraint annotation, e.g. {@code Size}
     * @param attributes the attributes of the annotation, e.g. {@code min}, {@code max}
     * @param invalidValue the value that failed; only measured, never echoed
     * @return one {@code errors[]} item
     */
    static Map<String, Object> fromConstraint(String field, String constraint,
                                              Map<String, Object> attributes, Object invalidValue) {
        String name = constraint == null ? "" : constraint;
        if (REQUIRED_CONSTRAINTS.contains(name)) {
            return item(field, UsersErrorCode.VALIDATION_REQUIRED, Map.of());
        }
        if (FORMAT_CONSTRAINTS.contains(name)) {
            return item(field, UsersErrorCode.VALIDATION_INVALID_FORMAT, Map.of());
        }
        if (SIZE_CONSTRAINTS.contains(name)) {
            return size(field, attributes, invalidValue);
        }
        if (isRange(name)) {
            return item(field, UsersErrorCode.VALIDATION_OUT_OF_RANGE, bounds(name, attributes));
        }
        return item(field, UsersErrorCode.VALIDATION_INVALID_VALUE, Map.of());
    }

    private static boolean isRange(String constraint) {
        return LOWER_BOUND_CONSTRAINTS.contains(constraint) || UPPER_BOUND_CONSTRAINTS.contains(constraint)
                || BOTH_BOUNDS_CONSTRAINTS.contains(constraint) || SIGN_CONSTRAINTS.contains(constraint);
    }

    private static Map<String, Object> size(String field, Map<String, Object> attributes, Object invalidValue) {
        Object min = attributes.get(MIN);
        Object max = attributes.get(MAX);
        Integer length = lengthOf(invalidValue);
        if (length == null) {
            return item(field, UsersErrorCode.VALIDATION_INVALID_VALUE, Map.of());
        }
        String unit = invalidValue instanceof CharSequence ? ApiException.UNIT_CHARACTERS : ApiException.UNIT_ITEMS;
        Map<String, Object> params = new LinkedHashMap<>();
        boolean tooShort = min instanceof Number lower && length < lower.longValue();
        if (tooShort) {
            params.put(MIN, min);
            params.put(UNIT, unit);
            return item(field, UsersErrorCode.VALIDATION_TOO_SHORT, params);
        }
        putIfPresent(params, MAX, max);
        params.put(UNIT, unit);
        return item(field, UsersErrorCode.VALIDATION_TOO_LONG, params);
    }

    private static Map<String, Object> bounds(String constraint, Map<String, Object> attributes) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (LOWER_BOUND_CONSTRAINTS.contains(constraint)) {
            putIfPresent(params, MIN, attributes.get("value"));
        } else if (UPPER_BOUND_CONSTRAINTS.contains(constraint)) {
            putIfPresent(params, MAX, attributes.get("value"));
        } else if (BOTH_BOUNDS_CONSTRAINTS.contains(constraint)) {
            putIfPresent(params, MIN, attributes.get(MIN));
            putIfPresent(params, MAX, attributes.get(MAX));
        }
        return params;
    }

    private static void putIfPresent(Map<String, Object> params, String name, Object value) {
        if (value != null) {
            params.put(name, value);
        }
    }

    private static Integer lengthOf(Object value) {
        if (value instanceof CharSequence text) {
            return text.length();
        }
        if (value instanceof Collection<?> collection) {
            return collection.size();
        }
        if (value instanceof Map<?, ?> map) {
            return map.size();
        }
        if (value instanceof Object[] array) {
            return array.length;
        }
        return null;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.util.MultiValueMap;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Validates bounded collection parameters; callers supply fixed allowlists. */
public final class QueryParameters {
    /** Absolute upper bound for collection sizes. */
    public static final int MAX_SIZE = 100;
    /** Maximum length of an email filter. */
    public static final int EMAIL_LENGTH = 255;
    /**
     * Four account states need 47 characters. Retain the existing 255-character
     * raw-input budget for padded lists without coupling it to email validation.
     */
    private static final int CATEGORY_LENGTH = 255;
    /** Exactly one occurrence for scalar parameters. */
    private static final int SCALAR_COUNT = 1;
    /** Client parameters, never property paths. */
    private final MultiValueMap<String, String> values;

    /**
     * @param parameters supplied parameters
     * @param allowed explicit endpoint allowlist
     */
    public QueryParameters(MultiValueMap<String, String> parameters, Set<String> allowed) {
        for (String key : parameters.keySet()) {
            if (!allowed.contains(key)) {
                throw ApiException.validation("Unsupported query parameter.");
            }
        }
        this.values = parameters;
    }

    /**
     * @param parameters supplied keys, including historically ignored extras
     * @param newKeys keys opting into strict filtering, even when blank
     * @return whether the endpoint must retain its original paging parameter binding
     */
    public static boolean isLegacyPaging(MultiValueMap<String, String> parameters, Set<String> newKeys) {
        return newKeys.stream().noneMatch(parameters::containsKey);
    }

    /**
     * @param key scalar parameter name
     * @return single value or null
     */
    public String scalar(String key) {
        List<String> supplied = values.get(key);
        if (supplied == null) {
            return null;
        }
        if (supplied.size() != SCALAR_COUNT) {
            throw invalid(key);
        }
        return supplied.getFirst();
    }

    /**
     * @param key text parameter name
     * @param maximum maximum raw and normalized length
     * @return normalized text or null for blank input
     */
    public String text(String key, int maximum) {
        String raw = scalar(key);
        if (raw == null) {
            return null;
        }
        if (raw.length() > maximum) {
            throw invalid(key);
        }
        String normalized = raw.replaceAll("(?U)\\s+", " ").strip();
        return normalized.isEmpty() ? null : normalized;
    }

    /**
     * @param key UTC timestamp parameter name
     * @return parsed instant or null
     */
    public Instant instant(String key) {
        String raw = scalar(key);
        if (raw == null) {
            return null;
        }
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(raw);
            if (!ZoneOffset.UTC.equals(parsed.getOffset())) {
                throw invalid(key);
            }
            return parsed.toInstant();
        } catch (DateTimeParseException failure) {
            throw invalid(key, failure);
        }
    }

    /**
     * @param from inclusive lower bound parameter
     * @param to exclusive upper bound parameter
     * @return validated pair of bounds
     */
    public DateRange range(String from, String to) {
        Instant lower = instant(from);
        Instant upper = instant(to);
        if (lower != null && upper != null && !lower.isBefore(upper)) {
            throw invalid(from + "/" + to);
        }
        return new DateRange(lower, upper);
    }

    /**
     * @param key integer parameter name
     * @param fallback default value
     * @return integer value
     */
    public int integer(String key, int fallback) {
        String raw = scalar(key);
        try {
            return raw == null ? fallback : Integer.parseInt(raw);
        } catch (NumberFormatException failure) {
            throw invalid(key, failure);
        }
    }

    /**
     * @param <E> allowed enum type
     * @param key category parameter
     * @param type explicit endpoint enum
     * @return distinct OR values in first-seen order, ignoring empty tokens
     */
    public <E extends Enum<E>> List<E> categories(String key, Class<E> type) {
        List<String> raw = values.get(key);
        if (raw == null) {
            return List.of();
        }
        requireCategoryBudget(key, raw);
        Set<E> selected = new LinkedHashSet<>();
        for (String occurrence : raw) {
            if (occurrence == null) {
                continue;
            }
            for (String token : occurrence.split(",", -1)) {
                String normalized = token.replaceAll("(?U)^\\s+|\\s+$", "");
                if (normalized.isEmpty()) {
                    continue;
                }
                try {
                    selected.add(Enum.valueOf(type, normalized));
                } catch (IllegalArgumentException failure) {
                    throw invalid(key, failure);
                }
            }
        }
        return List.copyOf(selected);
    }

    private static void requireCategoryBudget(String key, List<String> raw) {
        if (raw.size() > CATEGORY_LENGTH + 1) {
            throw invalid(key);
        }
        long length = raw.size() - 1L;
        for (String occurrence : raw) {
            length += occurrence == null ? 0 : occurrence.length();
            if (length > CATEGORY_LENGTH) {
                throw invalid(key);
            }
        }
    }

    /**
     * @param key invalid parameter name
     * @param failure parsing failure
     * @return validation error preserving internal cause
     */
    public static ApiException invalid(String key, Exception failure) {
        ApiException exception = invalid(key);
        exception.initCause(failure);
        return exception;
    }

    /**
     * @param key invalid parameter name, never its value
     * @return repository validation error
     */
    public static ApiException invalid(String key) {
        return ApiException.validation("Invalid query parameter: " + key + ".");
    }

    /**
     * @param from inclusive lower bound
     * @param to exclusive upper bound
     */
    public record DateRange(Instant from, Instant to) { }
}

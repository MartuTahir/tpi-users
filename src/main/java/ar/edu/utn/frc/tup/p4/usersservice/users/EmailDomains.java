package ar.edu.utn.frc.tup.p4.usersservice.users;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normalization and validation rules for organization email domains. */
public final class EmailDomains {

    /** Maximum total length of a DNS domain name. */
    public static final int MAX_DOMAIN_LENGTH = 253;

    /** Maximum number of domain entries accepted by an organization policy. */
    public static final int MAX_DOMAIN_COUNT = 100;

    /** DNS domains without a leading at-sign, wildcard, or single-label host. */
    public static final String DOMAIN_PATTERN = "(?i)^(?=.{1,253}$)"
            + "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+"
            + "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$";

    /** Compiled validation pattern for domain values. */
    private static final Pattern DOMAIN = Pattern.compile(DOMAIN_PATTERN);

    private EmailDomains() { }

    /**
     * Trims, lowercases and de-duplicates domain values.
     *
     * @param values domains to normalize
     * @return normalized domains, sorted and unique
     */
    public static List<String> normalize(Collection<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().map(value -> value == null ? null : value.trim().toLowerCase(Locale.ROOT))
                .distinct().sorted(Comparator.nullsLast(String::compareTo)).toList();
    }

    /**
     * Normalizes an organization policy, accepting one optional leading {@code @}.
     *
     * @param values domains to normalize
     * @return lowercase, unique domains without an at-sign
     */
    public static List<String> normalizePolicy(Collection<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().map(value -> {
            if (value == null) {
                return null;
            }
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            return normalized.startsWith("@") ? normalized.substring(1) : normalized;
        }).distinct().sorted(Comparator.nullsLast(String::compareTo)).toList();
    }

    /**
     * Tests a normalized domain against the supported DNS form.
     *
     * @param domain domain value to validate
     * @return {@code true} when the value is a supported DNS domain
     */
    public static boolean valid(String domain) {
        return domain != null && DOMAIN.matcher(domain).matches();
    }

    /**
     * Returns the normalized domain portion of an address, or null if absent.
     *
     * @param email address to inspect
     * @return normalized domain, or {@code null} when absent
     */
    public static String fromEmail(String email) {
        if (email == null) {
            return null;
        }
        int at = email.lastIndexOf('@');
        if (at < 0 || at == email.length() - 1) {
            return null;
        }
        String domain = email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
        return domain.isEmpty() ? null : domain;
    }
}

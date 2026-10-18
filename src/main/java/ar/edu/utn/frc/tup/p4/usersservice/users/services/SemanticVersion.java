package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed `major.minor.patch` terms-version code, used to keep a new version from
 * being scheduled behind the one currently ACTIVE (DEC-T05/versionCode UX).
 *
 * @param major the major number
 * @param minor the minor number
 * @param patch the patch number
 */
@SuppressWarnings("PMD.CommentSize")
public record SemanticVersion(int major, int minor, int patch) implements Comparable<SemanticVersion> {

    /** Matches the full `vX.Y.Z` form. */
    private static final Pattern FULL = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)$", Pattern.CASE_INSENSITIVE);
    /** Matches the legacy bare `vN` form, from before `X.Y.Z` existed. */
    private static final Pattern LEGACY = Pattern.compile("^v?(\\d+)$", Pattern.CASE_INSENSITIVE);
    /** Regex group index of the major number in {@link #FULL}/{@link #LEGACY}. */
    private static final int GROUP_MAJOR = 1;
    /** Regex group index of the minor number in {@link #FULL}. */
    private static final int GROUP_MINOR = 2;
    /** Regex group index of the patch number in {@link #FULL}. */
    private static final int GROUP_PATCH = 3;

    /**
     * Parses a version code as `vX.Y.Z`, or, for versions created before that format
     * existed, a bare `vN` as `N.0.0`. Mirrors the frontend's own parser exactly.
     * A syntactically matching code whose digits overflow {@code int} parses to
     * empty, same as a code that does not match either form at all - this method
     * never throws.
     *
     * @param code the version code to parse
     * @return the parsed version, or empty if it matches neither form or overflows
     */
    public static Optional<SemanticVersion> parse(String code) {
        if (code == null) {
            return Optional.empty();
        }
        String trimmed = code.trim();
        try {
            Matcher full = FULL.matcher(trimmed);
            if (full.matches()) {
                return Optional.of(new SemanticVersion(Integer.parseInt(full.group(GROUP_MAJOR)),
                        Integer.parseInt(full.group(GROUP_MINOR)), Integer.parseInt(full.group(GROUP_PATCH))));
            }
            Matcher legacy = LEGACY.matcher(trimmed);
            return legacy.matches()
                    ? Optional.of(new SemanticVersion(Integer.parseInt(legacy.group(GROUP_MAJOR)), 0, 0))
                    : Optional.empty();
        } catch (NumberFormatException overflow) {
            return Optional.empty();
        }
    }

    /**
     * @param candidate a version code to check
     * @param reference the version code it must be strictly higher than
     * @return true when both parse and candidate is higher; also true (never blocks) when
     *         either fails to parse - this is defense-in-depth, not a format validator.
     *         {@code CreateTermsVersionRequest.versionCode} is what actually enforces the
     *         `vX.Y.Z` shape for anything created going forward (DEC-T18); this only ever
     *         has to fail open for a code that pre-dates that validation.
     */
    public static boolean isHigher(String candidate, String reference) {
        Optional<SemanticVersion> candidateParsed = parse(candidate);
        Optional<SemanticVersion> referenceParsed = parse(reference);
        if (candidateParsed.isEmpty() || referenceParsed.isEmpty()) {
            return true;
        }
        return candidateParsed.get().compareTo(referenceParsed.get()) > 0;
    }

    @Override
    public int compareTo(SemanticVersion other) {
        int byMajor = Integer.compare(major, other.major);
        if (byMajor != 0) {
            return byMajor;
        }
        int byMinor = Integer.compare(minor, other.minor);
        return byMinor != 0 ? byMinor : Integer.compare(patch, other.patch);
    }
}

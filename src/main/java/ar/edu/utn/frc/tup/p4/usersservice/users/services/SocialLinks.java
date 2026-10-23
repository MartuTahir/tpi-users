package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns social profile addresses into the absolute URLs the extended profile
 * stores. A link fills the slot of its network (LinkedIn, GitHub, Instagram) when
 * it is a user profile and that slot is free; any other http(s) address is the
 * website. A profile can therefore also be the website. At most one link per slot.
 */
@SuppressWarnings("PMD.GodClass")
final class SocialLinks {

    /** A "&lt;" that opens a tag or comment; "&lt;3" and "1 &lt; 2" do not match. */
    static final Pattern HTML_TAG = Pattern.compile("<(?:/?[A-Za-z]|[!?])");

    /** {@code /in/{slug}}: 3 to 100 letters, digits or hyphens. */
    private static final Pattern LINKEDIN_PROFILE = Pattern.compile(
            "^/in/[A-Za-z0-9][A-Za-z0-9-]{1,98}[A-Za-z0-9]$");

    /** GitHub username: 1 to 39 characters, no leading, trailing or doubled hyphen. */
    private static final Pattern GITHUB_USER = Pattern.compile(
            "^/[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}$");

    /** Instagram username: 1 to 30 characters, no leading, trailing or doubled dot. */
    private static final Pattern INSTAGRAM_USER = Pattern.compile(
            "^/(?!\\.)(?!.*\\.\\.)[A-Za-z0-9._]{1,30}(?<!\\.)$");

    /** A URI scheme; {@code host:8080} is a port, not a scheme. */
    private static final Pattern SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:(?!\\d+(?:[/?#]|$))");

    /** Site sections that are not a person's GitHub profile. */
    private static final Set<String> GITHUB_RESERVED = Set.of(
            "about", "account", "apps", "codespaces", "collections", "contact", "customer-stories",
            "enterprise", "events", "explore", "features", "git-guides", "issues", "join", "login",
            "logout", "marketplace", "new", "notifications", "organizations", "orgs", "pricing",
            "pulls", "readme", "search", "security", "settings", "signup", "site", "sponsors",
            "team", "topics", "trending");

    /** Site sections that are not a person's Instagram profile. */
    private static final Set<String> INSTAGRAM_RESERVED = Set.of(
            "about", "accounts", "developer", "direct", "directory", "emails", "explore", "legal",
            "p", "privacy", "reel", "reels", "stories", "tags", "tv");

    /** The only hosts, besides their {@code www.} form, whose pages can be a profile. */
    private static final String GITHUB_HOST = "github.com";

    /** See {@link #GITHUB_HOST}. */
    private static final String INSTAGRAM_HOST = "instagram.com";

    /** Dropped so a {@code www.} host matches the bare domain. */
    private static final String WWW_PREFIX = "www.";

    /** Wire name of the field the links come in. */
    private static final String FIELD = "social_links";

    /** Developer-facing text for a link that is not an http(s) address. */
    private static final String DETAIL_ADDRESS = "A social link must be an http or https address.";

    private SocialLinks() {
    }

    /**
     * Turns each entry into an absolute http(s) URL. {@code null} means the field
     * was left out, so it is not the same as an empty list (which clears them).
     * Blank entries are dropped; a value without a scheme is stored as https.
     *
     * @param links the raw list, or {@code null} when not sent
     * @return the links to store, or {@code null} when not sent
     */
    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    static List<String> normalize(List<String> links) {
        if (links == null) {
            return null;
        }
        List<String> normalized = new ArrayList<>();
        Set<String> slots = new HashSet<>();
        for (String raw : links) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String url = canonical(raw.trim());
            if (!slots.add(slotOf(url, slots))) {
                throw ApiException.invalidValue(
                        "Only one link per network is allowed: LinkedIn, GitHub, Instagram and one website.", FIELD);
            }
            normalized.add(url);
        }
        return normalized;
    }

    /**
     * @param raw a non-blank trimmed candidate
     * @return an absolute http(s) URL
     */
    private static String canonical(String raw) {
        if (HTML_TAG.matcher(raw).find()) {
            throw ApiException.containsHtml("A social link cannot contain HTML.", FIELD);
        }
        String withScheme = SCHEME.matcher(raw).find() ? raw : "https://" + raw;
        URI uri = parse(withScheme);
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw ApiException.invalidFormat(DETAIL_ADDRESS, FIELD);
        }
        if (uri.getRawUserInfo() != null) {
            throw ApiException.invalidValue("A social link cannot contain credentials.", FIELD);
        }
        String canonical = lowerCaseSchemeAndHost(uri.normalize());
        if (canonical.length() > UserProfileDetails.SOCIAL_LINK_MAX_LENGTH) {
            throw ApiException.tooLong("A social link cannot exceed "
                    + UserProfileDetails.SOCIAL_LINK_MAX_LENGTH + " characters.", FIELD,
                    UserProfileDetails.SOCIAL_LINK_MAX_LENGTH, ApiException.UNIT_CHARACTERS);
        }
        return canonical;
    }

    /**
     * @param url a canonical link
     * @param taken the slots already filled by earlier links
     * @return the network of a profile with a free slot, otherwise website
     */
    private static String slotOf(String url, Set<String> taken) {
        URI uri = URI.create(url);
        String host = bareHost(uri.getHost());
        String path = profilePath(uri.getPath());
        String network = null;
        if (matchesDomain(host, "linkedin.com") && LINKEDIN_PROFILE.matcher(path).matches()) {
            network = "linkedin";
        } else if (GITHUB_HOST.equals(host) && GITHUB_USER.matcher(path).matches()
                && !GITHUB_RESERVED.contains(path.substring(1).toLowerCase(Locale.ROOT))) {
            network = "github";
        } else if (INSTAGRAM_HOST.equals(host) && INSTAGRAM_USER.matcher(path).matches()
                && !INSTAGRAM_RESERVED.contains(path.substring(1).toLowerCase(Locale.ROOT))) {
            network = "instagram";
        }
        return network == null || taken.contains(network) ? "website" : network;
    }

    /**
     * @param uri an absolute http(s) URI that already has a host
     * @return the address with a lower-case scheme and host, so two spellings
     *         of the same address are stored once
     */
    private static String lowerCaseSchemeAndHost(URI uri) {
        String authority = uri.getRawAuthority();
        String host = uri.getHost();
        int hostStart = authority.lastIndexOf(host);
        String lowerAuthority = authority.substring(0, hostStart)
                + host.toLowerCase(Locale.ROOT) + authority.substring(hostStart + host.length());
        String rest = uri.toString().substring(uri.getScheme().length() + "://".length() + authority.length());
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + lowerAuthority + rest;
    }

    /**
     * @param value the address, with a scheme
     * @return the parsed URI
     */
    private static URI parse(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw invalidAddress(ex);
        }
    }

    /**
     * @param hostname the URL host
     * @return the host without a trailing dot or a leading {@code www.}
     */
    private static String bareHost(String hostname) {
        String host = hostname.toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host.startsWith(WWW_PREFIX) ? host.substring(WWW_PREFIX.length()) : host;
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @param domain the registrable domain, such as {@code linkedin.com}
     * @return whether the host is that domain or a subdomain of it
     */
    private static boolean matchesDomain(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    /**
     * Path used to recognize a profile. A single trailing slash does not count.
     *
     * @param raw the URI path, possibly empty or percent-encoded
     * @return the path to match against a profile pattern
     */
    private static String profilePath(String raw) {
        String path = raw == null || raw.isEmpty() ? "/" : decode(raw);
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    /**
     * @param raw a percent-encoded path
     * @return the decoded path
     */
    private static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw invalidAddress(ex);
        }
    }

    /**
     * @param cause the parsing failure
     * @return the validation error for an address that cannot be read
     */
    private static ApiException invalidAddress(IllegalArgumentException cause) {
        ApiException failure = ApiException.invalidFormat(DETAIL_ADDRESS, FIELD);
        failure.initCause(cause);
        return failure;
    }
}

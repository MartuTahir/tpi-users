package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns social profile addresses into the absolute URLs the extended profile
 * stores. Only a LinkedIn, GitHub, Instagram or Discord user profile is kept.
 */
@SuppressWarnings("PMD.GodClass")
final class SocialLinks {

    /** A "&lt;" that opens a tag or comment; "&lt;3" and "1 &lt; 2" do not match. */
    private static final Pattern HTML_TAG = Pattern.compile("<(?:/?[A-Za-z]|[!?])");

    /** {@code /in/{slug}}: 3 to 100 letters, digits or hyphens. */
    private static final Pattern LINKEDIN_PROFILE = Pattern.compile(
            "^/in/[A-Za-z0-9][A-Za-z0-9-]{1,98}[A-Za-z0-9]$");

    /** GitHub username: 1 to 39 characters, no leading, trailing or doubled hyphen. */
    private static final Pattern GITHUB_USER = Pattern.compile(
            "^/[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}$");

    /** Instagram username: 1 to 30 characters, no leading, trailing or doubled dot. */
    private static final Pattern INSTAGRAM_USER = Pattern.compile(
            "^/(?!\\.)(?!.*\\.\\.)[A-Za-z0-9._]{1,30}(?<!\\.)$");

    /** Discord user id: {@code /users/{id}}, 17 to 20 digits. */
    private static final Pattern DISCORD_USER = Pattern.compile("^/users/[0-9]{17,20}$");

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

    /** Dropped so a {@code www.} host matches the bare domain. */
    private static final String WWW_PREFIX = "www.";

    private SocialLinks() {
    }

    /**
     * Turns each entry into an absolute http(s) URL. {@code null} means the field
     * was left out, so it is not the same as an empty list (which clears them).
     * Blank entries are dropped. A value without a scheme is stored as https.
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
        for (String raw : links) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String url = canonical(raw.trim());
            if (!normalized.contains(url)) {
                normalized.add(url);
            }
        }
        if (normalized.size() > UserProfileDetails.SOCIAL_LINK_LIMIT) {
            throw ApiException.validation("At most " + UserProfileDetails.SOCIAL_LINK_LIMIT
                    + " social links are allowed.");
        }
        return normalized;
    }

    /**
     * @param raw a non-blank trimmed candidate
     * @return an absolute http(s) URL
     */
    private static String canonical(String raw) {
        if (raw.length() > UserProfileDetails.SOCIAL_LINK_MAX_LENGTH) {
            throw ApiException.validation("A social link cannot exceed "
                    + UserProfileDetails.SOCIAL_LINK_MAX_LENGTH + " characters.");
        }
        if (HTML_TAG.matcher(raw).find()) {
            throw ApiException.validation("A social link cannot contain HTML.");
        }
        String withScheme = hasScheme(raw) ? raw : "https://" + raw;
        URI uri = parse(withScheme);
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw ApiException.validation("A social link must be an http or https address.");
        }
        if (withScheme.length() > UserProfileDetails.SOCIAL_LINK_MAX_LENGTH) {
            throw ApiException.validation("A social link cannot exceed "
                    + UserProfileDetails.SOCIAL_LINK_MAX_LENGTH + " characters.");
        }
        requireKnownProfile(uri);
        return withScheme;
    }

    /**
     * @param value the address, with a scheme
     * @return the parsed URI
     */
    private static URI parse(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException ex) {
            ApiException failure = ApiException.validation(
                    "A social link must be an http or https address.");
            failure.initCause(ex);
            throw failure;
        }
    }

    /**
     * @param uri an absolute http(s) URI that already has a host
     */
    private static void requireKnownProfile(URI uri) {
        String host = bareHost(uri.getHost());
        String path = profilePath(uri.getPath());
        if (matchesDomain(host, "linkedin.com")) {
            if (!LINKEDIN_PROFILE.matcher(path).matches()) {
                throw ApiException.validation(
                        "A LinkedIn link must be a profile address (linkedin.com/in/username).");
            }
            return;
        }
        if (matchesDomain(host, "github.com")) {
            if (!isGitHubProfile(host, path)) {
                throw ApiException.validation(
                        "A GitHub link must be a profile address (github.com/username).");
            }
            return;
        }
        if (matchesDomain(host, "instagram.com")) {
            if (!isInstagramProfile(host, path)) {
                throw ApiException.validation(
                        "An Instagram link must be a profile address (instagram.com/username).");
            }
            return;
        }
        if (isDiscordFamily(host)) {
            if (!isDiscordProfile(host, path)) {
                throw ApiException.validation(discordDetail(host, path));
            }
            return;
        }
        throw ApiException.validation(
                "A social link must be a LinkedIn, GitHub, Instagram or Discord profile.");
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @return whether the host belongs to Discord, including invite short links
     */
    private static boolean isDiscordFamily(String host) {
        return matchesDomain(host, "discord.com")
                || matchesDomain(host, "discordapp.com")
                || "discord.gg".equals(host);
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @param path a path already passed through {@link #profilePath(String)}
     * @return whether this is {@code discord.com/users/{id}}
     */
    private static boolean isDiscordProfile(String host, String path) {
        return ("discord.com".equals(host) || "discordapp.com".equals(host))
                && DISCORD_USER.matcher(path).matches();
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @param path a path already passed through {@link #profilePath(String)}
     * @return why this Discord address is not a user profile
     */
    private static String discordDetail(String host, String path) {
        if ("discord.gg".equals(host) || "/invite".equals(path) || path.startsWith("/invite/")) {
            return "A Discord link must be a user profile (discord.com/users/id), not a server invite.";
        }
        return "A Discord link must be a user profile (discord.com/users/id).";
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
            ApiException failure = ApiException.validation(
                    "A social link must be an http or https address.");
            failure.initCause(ex);
            throw failure;
        }
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @param path a path already passed through {@link #profilePath(String)}
     * @return whether this is {@code github.com/{username}}
     */
    private static boolean isGitHubProfile(String host, String path) {
        return "github.com".equals(host)
                && GITHUB_USER.matcher(path).matches()
                && !GITHUB_RESERVED.contains(path.substring(1).toLowerCase(Locale.ROOT));
    }

    /**
     * @param host a host already passed through {@link #bareHost(String)}
     * @param path a path already passed through {@link #profilePath(String)}
     * @return whether this is {@code instagram.com/{username}}
     */
    private static boolean isInstagramProfile(String host, String path) {
        return "instagram.com".equals(host)
                && INSTAGRAM_USER.matcher(path).matches()
                && !INSTAGRAM_RESERVED.contains(path.substring(1).toLowerCase(Locale.ROOT));
    }

    /**
     * @param value a trimmed candidate
     * @return whether it already starts with a URI scheme
     */
    private static boolean hasScheme(String value) {
        int colon = value.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        for (int i = 0; i < colon; i++) {
            char c = value.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (i > 0 && ((c >= '0' && c <= '9') || c == '+' || c == '.' || c == '-'));
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}

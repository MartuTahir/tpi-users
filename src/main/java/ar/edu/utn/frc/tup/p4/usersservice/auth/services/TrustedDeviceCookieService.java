package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * DEC-56: builds and reads the trusted-device cookie, one per user. The name is
 * {@code fu_td_<id>} with {@code <id>} the first 12 hex digits of the SHA-256 of the user id,
 * so two people sharing a browser each keep their own and a cookie never names a user.
 *
 * <p>Path {@code /api/users/} covers the login, the second-factor verification and the
 * management routes, and clearing a cookie needs the same Path. It is HttpOnly and
 * SameSite=Strict, Secure by configuration, and carries no Domain. Logout does not clear
 * it: the trust has to survive the session.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public class TrustedDeviceCookieService {

    /** Prefix of every trusted-device cookie name. */
    public static final String COOKIE_PREFIX = "fu_td_";

    /** Narrowest Path that covers every route that reads or clears it. */
    static final String PATH = "/api/users/";

    /** A token is 32 random bytes in Base64url: 43 characters, no padding. */
    private static final Pattern TOKEN_FORMAT = Pattern.compile("^[A-Za-z0-9_-]{43}$");

    /** Bytes of randomness in a token. */
    private static final int TOKEN_BYTES = 32;

    /** Hex digits of the user digest kept in the cookie name. */
    private static final int NAME_HEX = 12;

    /** Source of the tokens. */
    private final SecureRandom random = new SecureRandom();

    /** Whether cookies must be issued with the Secure attribute. */
    private final CookieProperties cookieProps;

    /** Lifetime of the cookie. */
    private final TrustedDeviceProperties props;

    /**
     * @param cookieProperties whether cookies must be issued as Secure
     * @param properties lifetime of the cookie
     */
    public TrustedDeviceCookieService(CookieProperties cookieProperties, TrustedDeviceProperties properties) {
        this.cookieProps = cookieProperties;
        this.props = properties;
    }

    /**
     * @param userId the user the cookie belongs to
     * @return the cookie name of that user
     */
    public static String nameFor(UUID userId) {
        byte[] digest = TokenHashing.sha256Bytes(userId.toString());
        return COOKIE_PREFIX + HexFormat.of().formatHex(digest).substring(0, NAME_HEX);
    }

    /**
     * @return a fresh random token, 43 Base64url characters
     */
    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * @param token the plaintext token
     * @return its SHA-256 as Base64url, the only form Redis keeps
     */
    public String hash(String token) {
        return TokenHashing.sha256Base64Url(token);
    }

    /**
     * @param value what a cookie carried
     * @return whether it has the shape of a token this service issued
     */
    public static boolean wellFormed(String value) {
        return value != null && TOKEN_FORMAT.matcher(value).matches();
    }

    /**
     * Reads this user's cookie and nobody else's.
     *
     * @param request the incoming request
     * @param userId the user who passed the password check
     * @return the raw cookie value, or {@code null} when the browser sent none
     */
    public String read(HttpServletRequest request, UUID userId) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String name = nameFor(userId);
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /**
     * Sets this user's cookie, renewing its lifetime.
     *
     * @param response the response to add the header to
     * @param userId the user the cookie belongs to
     * @param token the plaintext token
     */
    public void write(HttpServletResponse response, UUID userId, String token) {
        response.addHeader(HttpHeaders.SET_COOKIE, build(nameFor(userId), token, props.ttl()).toString());
    }

    /**
     * Tells the browser to delete this user's cookie.
     *
     * @param response the response to add the header to
     * @param userId the user the cookie belongs to
     */
    public void clear(HttpServletResponse response, UUID userId) {
        response.addHeader(HttpHeaders.SET_COOKIE, build(nameFor(userId), "", Duration.ZERO).toString());
    }

    /**
     * Binds the cookie operations to one exchange.
     *
     * @param request the incoming request
     * @param response the response being built
     * @return a transport the services use without seeing HTTP
     */
    public TrustedDeviceTransport transport(HttpServletRequest request, HttpServletResponse response) {
        return new TrustedDeviceTransport() {
            @Override
            public String read(UUID userId) {
                return TrustedDeviceCookieService.this.read(request, userId);
            }

            @Override
            public void write(UUID userId, String token) {
                TrustedDeviceCookieService.this.write(response, userId, token);
            }

            @Override
            public void clear(UUID userId) {
                TrustedDeviceCookieService.this.clear(response, userId);
            }
        };
    }

    private ResponseCookie build(String name, String value, Duration ttl) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(cookieProps.secure())
                .sameSite("Strict")
                .path(PATH)
                .maxAge(ttl)
                .build();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Builds every session Set-Cookie header (spec S02.1). Each namespace owns its
 * own cookie pair, so a platform page can never present an organization's
 * refresh (or the reverse): organization sessions use fu_at/fu_rt and platform
 * sessions use fu_pat/fu_prt. The refresh cookies use Path=/api/users/, not
 * Path=/, since a cookie has one Path value and this is the narrowest prefix
 * covering the refresh routes and the private logout route.
 * Clearing must reuse that same Path — see {@link #clearAccess(Namespace)} and
 * {@link #clearRefresh(Namespace)} — or the browser treats it as a different cookie.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class SessionCookieService {

    /** Name of the cookie carrying the short-lived access token. */
    public static final String ACCESS_COOKIE = "fu_at";
    /** Name of the cookie carrying the refresh token identifier. */
    public static final String REFRESH_COOKIE = "fu_rt";
    /** Name of the platform cookie carrying the short-lived access token. */
    public static final String PLATFORM_ACCESS_COOKIE = "fu_pat";
    /** Name of the platform cookie carrying the refresh token identifier. */
    public static final String PLATFORM_REFRESH_COOKIE = "fu_prt";
    /** Narrowest Path covering the refresh routes and the private logout route. */
    private static final String REFRESH_PATH = "/api/users/";
    /** Path scope for the access cookie: every route behind the gateway. */
    private static final String ACCESS_PATH = "/";

    /** Which session a cookie pair belongs to. */
    public enum Namespace {
        /** A session bound to one organization. */
        ORGANIZATION(ACCESS_COOKIE, REFRESH_COOKIE),
        /** A platform account session, bound to no organization. */
        PLATFORM(PLATFORM_ACCESS_COOKIE, PLATFORM_REFRESH_COOKIE);

        /** Access cookie name of this namespace. */
        private final String accessCookieName;
        /** Refresh cookie name of this namespace. */
        private final String refreshCookieName;

        Namespace(String access, String refresh) {
            this.accessCookieName = access;
            this.refreshCookieName = refresh;
        }

        /** @return the access cookie name of this namespace */
        public String accessCookie() {
            return accessCookieName;
        }

        /** @return the refresh cookie name of this namespace */
        public String refreshCookie() {
            return refreshCookieName;
        }
    }

    /** Whether cookies must be issued with the Secure attribute. */
    private final CookieProperties cookieProps;
    /** Configured TTLs for access and refresh tokens. */
    private final JwtProperties jwt;
    /** Lifetimes Backoffice can change. */
    private final DynamicParameters dynamicParameters;

    /**
     * @param cookieProperties whether cookies must be issued as Secure
     * @param jwtProperties configured TTLs for access and refresh tokens
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public SessionCookieService(CookieProperties cookieProperties, JwtProperties jwtProperties,
                                DynamicParameters dynamicParametersCache) {
        this.cookieProps = cookieProperties;
        this.jwt = jwtProperties;
        this.dynamicParameters = dynamicParametersCache;
    }

    /**
     * @param accessToken the signed access token to carry
     * @return the Set-Cookie header carrying the access token
     */
    public ResponseCookie access(String accessToken) {
        return access(accessToken, Namespace.ORGANIZATION);
    }

    /**
     * @param accessToken the signed access token to carry
     * @param namespace the session namespace that owns the cookie
     * @return the Set-Cookie header carrying the access token
     */
    public ResponseCookie access(String accessToken, Namespace namespace) {
        return build(namespace.accessCookie(), accessToken, ACCESS_PATH, jwt.accessTtl());
    }

    /**
     * @param accessToken the signed access token to carry
     * @param lifetime the shorter lifetime of a scoped support session
     * @return the Set-Cookie header carrying the access token
     */
    public ResponseCookie access(String accessToken, Duration lifetime) {
        return build(ACCESS_COOKIE, accessToken, ACCESS_PATH, lifetime);
    }

    /**
     * @param refreshJti id of the refresh token to carry
     * @return the Set-Cookie header carrying the refresh token identifier
     */
    public ResponseCookie refresh(String refreshJti) {
        return refresh(refreshJti, Namespace.ORGANIZATION);
    }

    /**
     * @param refreshJti id of the refresh token to carry
     * @param namespace the session namespace that owns the cookie
     * @return the Set-Cookie header carrying the refresh token identifier
     */
    public ResponseCookie refresh(String refreshJti, Namespace namespace) {
        return build(namespace.refreshCookie(), refreshJti, REFRESH_PATH, dynamicParameters.refreshTtl());
    }

    /**
     * A Set-Cookie header with Max-Age=0 tells the browser to delete it now.
     * @return the header that clears the access cookie
     */
    public ResponseCookie clearAccess() {
        return clearAccess(Namespace.ORGANIZATION);
    }

    /**
     * @param namespace the session namespace that owns the cookie
     * @return the header that clears that namespace's access cookie
     */
    public ResponseCookie clearAccess(Namespace namespace) {
        return build(namespace.accessCookie(), "", ACCESS_PATH, Duration.ZERO);
    }

    /**
     * A Set-Cookie header with Max-Age=0 tells the browser to delete it now.
     * @return the header that clears the refresh cookie
     */
    public ResponseCookie clearRefresh() {
        return clearRefresh(Namespace.ORGANIZATION);
    }

    /**
     * @param namespace the session namespace that owns the cookie
     * @return the header that clears that namespace's refresh cookie
     */
    public ResponseCookie clearRefresh(Namespace namespace) {
        return build(namespace.refreshCookie(), "", REFRESH_PATH, Duration.ZERO);
    }

    /**
     * Writes both session Set-Cookie headers on the response. The only place
     * that knows how a session reaches the browser, shared by login, refresh
     * and the invitation redeem.
     *
     * @param response the response to add the cookies to
     * @param tokens the freshly issued tokens
     */
    public void writeTo(HttpServletResponse response, TokenResponse tokens) {
        writeTo(response, tokens, Namespace.ORGANIZATION);
    }

    /**
     * Writes the session Set-Cookie headers of one namespace on the response.
     *
     * @param response the response to add the cookies to
     * @param tokens the freshly issued tokens
     * @param namespace the session namespace that owns the cookies
     */
    public void writeTo(HttpServletResponse response, TokenResponse tokens, Namespace namespace) {
        response.addHeader(HttpHeaders.SET_COOKIE, access(tokens.accessToken(), namespace).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refresh(tokens.refreshToken(), namespace).toString());
    }

    private ResponseCookie build(String name, String value, String path, Duration ttl) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(cookieProps.secure())
                .sameSite("Strict")
                .path(path)
                .maxAge(ttl)
                .build();
    }
}

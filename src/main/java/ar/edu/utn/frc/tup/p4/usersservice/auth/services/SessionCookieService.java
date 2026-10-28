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
 * Builds every session Set-Cookie header (spec S02.1). fu_rt uses
 * Path=/api/users/, not Path=/, since a cookie has one Path value and this
 * is the narrowest prefix covering both routes that read it.
 * Clearing must reuse that same Path — see {@link #clearAccess()} and
 * {@link #clearRefresh()} — or the browser treats it as a different cookie.
 */
@Component
public class SessionCookieService {

    /** Name of the cookie carrying the short-lived access token. */
    public static final String ACCESS_COOKIE = "fu_at";
    /** Name of the cookie carrying the refresh token identifier. */
    public static final String REFRESH_COOKIE = "fu_rt";
    /** Narrowest Path shared by the two routes reading the refresh cookie. */
    private static final String REFRESH_PATH = "/api/users/";
    /** Path scope for the access cookie: every route behind the gateway. */
    private static final String ACCESS_PATH = "/";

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
        return build(ACCESS_COOKIE, accessToken, ACCESS_PATH, jwt.accessTtl());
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
        return build(REFRESH_COOKIE, refreshJti, REFRESH_PATH, dynamicParameters.refreshTtl());
    }

    /**
     * A Set-Cookie header with Max-Age=0 tells the browser to delete it now.
     * @return the header that clears the access cookie
     */
    public ResponseCookie clearAccess() {
        return build(ACCESS_COOKIE, "", ACCESS_PATH, Duration.ZERO);
    }

    /**
     * A Set-Cookie header with Max-Age=0 tells the browser to delete it now.
     * @return the header that clears the refresh cookie
     */
    public ResponseCookie clearRefresh() {
        return build(REFRESH_COOKIE, "", REFRESH_PATH, Duration.ZERO);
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
        response.addHeader(HttpHeaders.SET_COOKIE, access(tokens.accessToken()).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refresh(tokens.refreshToken()).toString());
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

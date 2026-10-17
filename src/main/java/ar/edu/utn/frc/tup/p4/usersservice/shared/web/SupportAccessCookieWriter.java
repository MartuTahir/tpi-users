package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Builds the access-only cookie used by temporary support sessions. */
@Component
public class SupportAccessCookieWriter {

    /** Name of the access cookie shared with the gateway. */
    private static final String ACCESS_COOKIE = "fu_at";
    /** Name of the platform refresh cookie, cleared at the support boundary. */
    private static final String REFRESH_COOKIE = "fu_rt";
    /** Path used by the regular session writer for refresh tokens. */
    private static final String REFRESH_PATH = "/api/users/";

    /** Deployment cookie policy used for secure transport. */
    private final CookieProperties properties;

    /**
     * Creates the writer with the deployment's cookie security setting.
     *
     * @param cookieProperties cookie security and path configuration
     */
    public SupportAccessCookieWriter(CookieProperties cookieProperties) {
        this.properties = cookieProperties;
    }

    /**
     * Returns the HttpOnly access cookie bounded by the support session lifetime.
     *
     * @param token signed support access token
     * @param lifetime effective session lifetime
     * @return access cookie configured for the support session
     */
    public ResponseCookie access(String token, Duration lifetime) {
        return ResponseCookie.from(ACCESS_COOKIE, token)
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite("Strict")
                .path("/")
                .maxAge(lifetime)
                .build();
    }

    /** Clears the previous browser access token on support exit.
     * @return expired access cookie
     */
    public ResponseCookie clearAccess() {
        return ResponseCookie.from(ACCESS_COOKIE, "")
                .httpOnly(true).secure(properties.secure()).sameSite("Strict").path("/")
                .maxAge(Duration.ZERO).build();
    }

    /** Clears the platform refresh cookie at the same path used during login.
     * @return expired refresh cookie
     */
    public ResponseCookie clearRefresh() {
        return ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(properties.secure()).sameSite("Strict").path(REFRESH_PATH)
                .maxAge(Duration.ZERO).build();
    }
}

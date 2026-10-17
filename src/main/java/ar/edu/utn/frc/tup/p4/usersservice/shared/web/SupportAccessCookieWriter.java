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
}

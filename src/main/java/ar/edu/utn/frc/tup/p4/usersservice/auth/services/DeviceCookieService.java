package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Hands the browser its device id. The cookie is only set when the browser did not have one,
 * and Path=/api/ so that it reaches every service behind the gateway (the attendance service
 * reads it when a student confirms).
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public class DeviceCookieService {

    /** Narrowest Path that covers every route behind the gateway. */
    private static final String PATH = "/api/";

    /** Whether cookies must be issued with the Secure attribute. */
    private final CookieProperties cookieProps;

    /** Lifetime of the cookie. */
    private final DeviceHistoryProperties props;

    /**
     * @param cookieProperties whether cookies must be issued as Secure
     * @param properties lifetime of the cookie
     */
    public DeviceCookieService(CookieProperties cookieProperties, DeviceHistoryProperties properties) {
        this.cookieProps = cookieProperties;
        this.props = properties;
    }

    /**
     * Sets the device cookie when the login minted a new device id.
     *
     * @param response the response of a successful login
     * @param client the origin of the login
     */
    public void writeIfIssued(HttpServletResponse response, ClientContext client) {
        if (client == null || !client.deviceIssued() || client.deviceId() == null) {
            return;
        }
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie
                .from(ClientContextResolver.DEVICE_COOKIE, client.deviceId())
                .httpOnly(true)
                .secure(cookieProps.secure())
                .sameSite("Strict")
                .path(PATH)
                .maxAge(props.cookieTtl())
                .build().toString());
    }
}

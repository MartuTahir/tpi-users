package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies {@link PrivacySupportDenial} to every privacy admin endpoint using
 * the permission each one declares in {@code @RequirePermission}, so the
 * check cannot be forgotten on a new method.
 */
@Component
public final class PrivacyPermissionInterceptor implements HandlerInterceptor {

    /** Marks the platform namespace. */
    private static final String PLATFORM = "/platform/privacy/";

    /** The check. */
    private final PrivacySupportDenial denial;

    /** @param supportDenial the check */
    public PrivacyPermissionInterceptor(PrivacySupportDenial supportDenial) {
        this.denial = supportDenial;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) {
        if (handler instanceof HandlerMethod method) {
            RequirePermission required = method.getMethodAnnotation(RequirePermission.class);
            if (required != null) {
                Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
                GatewayPrincipal principal = authentication != null
                        && authentication.getPrincipal() instanceof GatewayPrincipal gateway
                        ? gateway : null;
                denial.require(principal, required.value(),
                        request.getRequestURI().contains(PLATFORM));
            }
        }
        return true;
    }
}

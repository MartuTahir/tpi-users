package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Keeps a platform user's temporary organization support session read-only. */
@Component
public final class SupportReadOnlyInterceptor implements HandlerInterceptor {

    /** The sole write route that ends support access. */
    private static final String SUPPORT_EXIT_SUFFIX = "/platform/support-grants/session/exit";

    /** Persisted account namespace used to recognize platform support actors. */
    private final UserRepository users;

    /** @param userRepository persisted account ownership */
    public SupportReadOnlyInterceptor(UserRepository userRepository) {
        this.users = userRepository;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isPerson() || principal.organizationId() == null) {
            return true;
        }
        User actor = users.findByIdAndDeletedAtIsNull(principal.id()).orElse(null);
        if (actor == null || actor.getOrganizationId() != null) {
            return true;
        }
        boolean endsSupportSession = "POST".equalsIgnoreCase(request.getMethod())
                && request.getRequestURI().endsWith(SUPPORT_EXIT_SUFFIX);
        boolean readOnlyMethod = "GET".equalsIgnoreCase(request.getMethod())
                || "HEAD".equalsIgnoreCase(request.getMethod())
                || "OPTIONS".equalsIgnoreCase(request.getMethod());
        if (!readOnlyMethod && !endsSupportSession) {
            throw ApiException.accessDenied();
        }
        return true;
    }
}

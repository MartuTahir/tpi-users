package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.authz.AuthzErrorResponder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Answers the denials of the authorization starter with this service's error
 * contract. The starter's default body has no {@code code}, {@code params},
 * {@code errors} or {@code timestamp}; here both answers go through the same
 * builder as {@link ApiException}, so a starter 403 or 404 cannot be told
 * apart from the one a controller raises for the same request.
 */
@Component
public class UsersAuthzErrorResponder implements AuthzErrorResponder {

    /** Builds every problem body of the service. */
    private final GlobalExceptionHandler problems;

    /**
     * @param globalExceptionHandler builder of the service's problem bodies
     */
    public UsersAuthzErrorResponder(GlobalExceptionHandler globalExceptionHandler) {
        this.problems = globalExceptionHandler;
    }

    /** @return the 404 a missing row answers with */
    @Override
    public ResponseEntity<?> notFound() {
        return problems.api(ApiException.routeNotFound(), currentRequest());
    }

    /** @return the 403 a caller without permission answers with */
    @Override
    public ResponseEntity<?> denied() {
        return problems.api(ApiException.accessDenied(), currentRequest());
    }

    private static HttpServletRequest currentRequest() {
        return ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
    }
}

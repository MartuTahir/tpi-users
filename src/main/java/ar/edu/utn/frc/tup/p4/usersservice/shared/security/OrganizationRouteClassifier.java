package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.springframework.stereotype.Component;

/** Explicit route classes used by the gateway identity filter. */
@Component
public final class OrganizationRouteClassifier {

    /**
     * Classifies a request path by the organization context it requires.
     *
     * @param path request path below the service prefix, or {@code null}
     * @return the organization contract that applies to the path
     */
    public OrganizationRouteClass classify(String path) {
        if (path == null) {
            return OrganizationRouteClass.NON_SERVICE;
        }
        if (path.equals("/api/users/public/auth/token")
                || path.startsWith("/api/users/internal/authz/")
                || path.equals("/api/users/internal/authz")
                || path.equals("/api/users/platform/permissions/catalogue")
                || path.startsWith("/.well-known/")
                || path.equals("/api/users/actuator/health")
                || path.startsWith("/api/users/actuator/health/")
                || path.equals("/api/users/actuator/prometheus")
                || path.equals("/actuator/health") || path.startsWith("/actuator/health/")
                || path.equals("/actuator/prometheus")) {
            return OrganizationRouteClass.SERVICE_ORGLESS;
        }
        if (path.equals("/api/users/me") || path.startsWith("/api/users/me/")
                || path.startsWith("/api/users/platform/")
                || path.startsWith("/api/users/auth/")
                || path.equals("/api/users/permissions/catalogue")
                || path.equals("/api/users/packs") || path.startsWith("/api/users/packs/")
                || path.equals("/api/users/access") || path.startsWith("/api/users/access/")) {
            return OrganizationRouteClass.PLATFORM;
        }
        if (path.startsWith("/api/users/public/")) {
            return OrganizationRouteClass.NON_SERVICE;
        }
        if (path.startsWith("/api/users/")) {
            return OrganizationRouteClass.SERVICE_TENANT;
        }
        return OrganizationRouteClass.NON_SERVICE;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.springframework.stereotype.Component;

/** Explicit route classes used by the gateway identity filter. */
@Component
@SuppressWarnings("PMD.AtLeastOneConstructor") // Stateless: the route table is code, not configuration.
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
        if ("/api/users/public/auth/token".equals(path)
                || path.startsWith("/api/users/internal/privacy/")
                || path.startsWith("/api/users/internal/authz/")
                || "/api/users/internal/authz".equals(path)
                || "/api/users/platform/permissions/catalogue".equals(path)
                || path.startsWith("/.well-known/")
                || "/api/users/actuator/health".equals(path)
                || path.startsWith("/api/users/actuator/health/")
                || "/api/users/actuator/prometheus".equals(path)
                || "/actuator/health".equals(path) || path.startsWith("/actuator/health/")
                || "/actuator/prometheus".equals(path)) {
            return OrganizationRouteClass.SERVICE_ORGLESS;
        }
        if ("/api/users/me".equals(path) || path.startsWith("/api/users/me/")
                || path.startsWith("/api/users/platform/")
                || path.startsWith("/api/users/auth/")
                || "/api/users/permissions/catalogue".equals(path)
                || "/api/users/packs".equals(path) || path.startsWith("/api/users/packs/")
                || "/api/users/access".equals(path) || path.startsWith("/api/users/access/")) {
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

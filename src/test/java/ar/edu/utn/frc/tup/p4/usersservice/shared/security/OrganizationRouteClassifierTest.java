package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class OrganizationRouteClassifierTest {
    private final OrganizationRouteClassifier routes = new OrganizationRouteClassifier();

    @Test
    void declared_route_classes_cover_orgless_platform_public_and_tenant_paths() {
        assertThat(routes.classify("/api/users/public/auth/token"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/api/users/internal/authz/permissions"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/.well-known/jwks.json"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/api/users/platform/organizations"))
                .isEqualTo(OrganizationRouteClass.PLATFORM);
        assertThat(routes.classify("/api/users/public/organizations/utn"))
                .isEqualTo(OrganizationRouteClass.NON_SERVICE);
        assertThat(routes.classify("/api/users/whitelist"))
                .isEqualTo(OrganizationRouteClass.SERVICE_TENANT);
        assertThat(routes.classify("/api/users/actuator/health"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/api/users/actuator/health/readiness"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/api/users/actuator/prometheus"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/actuator/health"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
        assertThat(routes.classify("/actuator/health/readiness"))
                .isEqualTo(OrganizationRouteClass.SERVICE_ORGLESS);
    }
}

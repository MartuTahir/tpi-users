package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ResourceOrgGuardTest {
    final AuthzProperties properties = new AuthzProperties();
    final ResourceOrgGuard guard = new ResourceOrgGuard(properties, SupportAccessChecker.denyAll(), new DecisionLogger());

    @ParameterizedTest @EnumSource(AuthzProperties.Mode.class)
    void organizationGuardIsEnforcedInEveryMode(AuthzProperties.Mode mode) {
        properties.setMode(mode);
        guard.require(identity(ORG), ORG);
        assertThatThrownBy(() -> guard.require(identity(ORG), OTHER_ORG)).isInstanceOf(ResourceNotFoundException.class);
    }
    @Test void platformRequiresSupportAndOrgRoleCannotBypass() {
        assertThatThrownBy(() -> guard.require(identity(null, "ADMIN"), ORG)).isInstanceOf(ResourceNotFoundException.class);
        var support = new ResourceOrgGuard(properties, (identity, org) -> identity.userId().equals(USER) && org.equals(ORG), new DecisionLogger());
        support.require(identity(null), ORG);
        assertThatThrownBy(() -> support.require(identity(OTHER_ORG), ORG)).isInstanceOf(ResourceNotFoundException.class);
    }
    @Test void supportFailureDenies() {
        var broken = new ResourceOrgGuard(properties, (identity, org) -> { throw new IllegalStateException(); }, new DecisionLogger());
        assertThatThrownBy(() -> broken.require(identity(null), ORG)).isInstanceOf(ResourceNotFoundException.class);
    }
    @Test void missingContextAndMissingResourceOrganizationDeny() {
        assertThatThrownBy(() -> guard.require(ORG)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.require(identity(ORG), null)).isInstanceOf(ResourceNotFoundException.class);
    }
    @Test void malformedOrganizationHeaderCannotBecomePlatformIdentity() {
        var request = request();
        request.removeHeader("X-Organization-Id");
        request.addHeader("X-Organization-Id", "malformed");
        var identity = AuthzIdentity.from(request, properties.getHeaders());
        var permissiveSupport = new ResourceOrgGuard(properties, (actor, org) -> true, new DecisionLogger());
        assertThat(identity.valid()).isFalse();
        assertThatThrownBy(() -> permissiveSupport.require(identity, ORG)).isInstanceOf(ResourceNotFoundException.class);
    }
}

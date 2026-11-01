package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class ServiceEndpointArchitectureTest {
    static class Controller {
        @PreAuthorize("hasAuthority('course.cohort.read')")
        public void missingRule() { }

        @PreAuthorize("hasAuthority('course.cohort.write') and hasRole('MS')")
        @RequirePermission(value = "course.cohort.write", serviceScopes = "course.cohort.write")
        public void protectedRule() { }

        @PreAuthorize("principal.isPerson()")
        public void personOnly() { }

        @PreAuthorize("hasAuthority('ROLE_MS')")
        public void publicException() { }

        @PreAuthorize("!hasRole('MS')")
        public void negativeGuard() { }

        @PreAuthorize("isAuthenticated()")
        public void anyAuthenticated() { }

        @PreAuthorize("permitAll()")
        public void everyone() { }

        @PreAuthorize("hasRole('ADMIN') or isAuthenticated()")
        public void adminOrAnyAuthenticated() { }

        @PreAuthorize("isAuthenticated() and hasRole('ADMIN')")
        public void authenticatedAdminOnly() { }

        @PreAuthorize("isAuthenticated() and !hasRole('ADMIN')")
        public void authenticatedAndNotAdmin() { }

        @PreAuthorize("isAuthenticated() and permitAll()")
        public void authenticatedAndPermitAll() { }

        @PreAuthorize("isAuthenticated() and !hasRole('MS')")
        public void authenticatedAndNotService() { }

        @PreAuthorize("isAuthenticated() and not hasRole('ROLE_MS')")
        public void authenticatedAndTextualNotService() { }

        @PreAuthorize("hasAuthority('course.cohort.read') and !hasRole('MS')")
        public void scopeAndNotService() { }

        @PreAuthorize("isAuthenticated() or !hasRole('MS')")
        public void authenticatedOrNotService() { }

        @PreAuthorize("!hasRole('MS') or isAuthenticated()")
        public void notServiceOrAuthenticated() { }

        @PreAuthorize("isAuthenticated() and !!hasRole('MS')")
        public void doubleNegationOfService() { }

        @PreAuthorize("isAuthenticated() && !hasAuthority('course.admin')")
        public void authenticatedAndNotAuthority() { }

        @PreAuthorize("isAuthenticated() and not hasRole('ADMIN')")
        public void authenticatedAndTextualNot() { }

        @PreAuthorize("isAuthenticated() and hasRole('ADMIN') == false")
        public void authenticatedAndRoleEqualsFalse() { }

        @PreAuthorize("isAuthenticated() and (hasRole('ADMIN') and hasAuthority('ROLE_STAFF'))")
        public void parenthesizedPersonOnlyConjunction() { }

        @PreAuthorize("isAuthenticated() and hasRole('ADMIN') or isAuthenticated()")
        public void adminBranchOrAnyAuthenticated() { }

        @PreAuthorize("isAuthenticated()")
        @RequirePermission(value = "course.cohort.read", serviceScopes = "course.cohort.read")
        public void authenticatedWithServiceScopes() { }
    }

    @Test void failsForServiceReachableMappingWithoutServiceScopes() throws Exception {
        var context = context();
        register(context, "/service/{id}", Controller.class.getMethod("missingRule"));

        assertThatThrownBy(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GET /service/{id}")
                .hasMessageContaining("serviceScopes");
    }

    @Test void checksRealMappingsAndAcceptsExplicitNamedRouteExceptions() throws Exception {
        var context = context();
        register(context, "/service", Controller.class.getMethod("protectedRule"));
        register(context, "/person", Controller.class.getMethod("personOnly"));
        register(context, "/health", Controller.class.getMethod("publicException"));

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context,
                Map.of("public-health-route", "GET /health"))).doesNotThrowAnyException();
    }

    @Test void negativeServiceGuardIsPersonOnly() throws Exception {
        var context = context();
        register(context, "/negative", Controller.class.getMethod("negativeGuard"));

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .doesNotThrowAnyException();
    }

    @Test void failsClosedForGenericAuthenticatedExpressionsThatAdmitServices() throws Exception {
        var context = context();
        register(context, "/any", Controller.class.getMethod("anyAuthenticated"));
        register(context, "/open", Controller.class.getMethod("everyone"));
        register(context, "/either", Controller.class.getMethod("adminOrAnyAuthenticated"));

        assertThatThrownBy(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GET /any")
                .hasMessageContaining("GET /open")
                .hasMessageContaining("GET /either")
                .hasMessageContaining("serviceScopes");
    }

    @Test void failsClosedForCompoundGenericExpressionsWithoutAProvenPersonOnlyRole() throws Exception {
        var context = context();
        register(context, "/not-admin", Controller.class.getMethod("authenticatedAndNotAdmin"));
        register(context, "/both-generic", Controller.class.getMethod("authenticatedAndPermitAll"));
        register(context, "/not-authority", Controller.class.getMethod("authenticatedAndNotAuthority"));
        register(context, "/admin-or-any", Controller.class.getMethod("adminBranchOrAnyAuthenticated"));
        register(context, "/textual-not", Controller.class.getMethod("authenticatedAndTextualNot"));
        register(context, "/equals-false", Controller.class.getMethod("authenticatedAndRoleEqualsFalse"));

        assertThatThrownBy(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GET /not-admin")
                .hasMessageContaining("GET /both-generic")
                .hasMessageContaining("GET /not-authority")
                .hasMessageContaining("GET /admin-or-any")
                .hasMessageContaining("GET /textual-not")
                .hasMessageContaining("GET /equals-false");
    }

    @Test void aConjunctionThatExcludesTheServiceRoleIsPersonOnly() throws Exception {
        var context = context();
        register(context, "/person-a", Controller.class.getMethod("authenticatedAndNotService"));
        register(context, "/person-b", Controller.class.getMethod("authenticatedAndTextualNotService"));
        register(context, "/person-c", Controller.class.getMethod("scopeAndNotService"));

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .doesNotThrowAnyException();
    }

    @Test void excludingTheServiceRoleOnlyCountsInAProvenConjunction() throws Exception {
        var context = context();
        register(context, "/either", Controller.class.getMethod("authenticatedOrNotService"));
        register(context, "/reversed", Controller.class.getMethod("notServiceOrAuthenticated"));
        register(context, "/double-negation", Controller.class.getMethod("doubleNegationOfService"));

        assertThatThrownBy(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GET /either")
                .hasMessageContaining("GET /reversed")
                .hasMessageContaining("GET /double-negation");
    }

    @Test void genericAuthenticatedRoutesPassWithServiceScopesOrANamedException() throws Exception {
        var context = context();
        register(context, "/scoped", Controller.class.getMethod("authenticatedWithServiceScopes"));
        register(context, "/whoami", Controller.class.getMethod("anyAuthenticated"));

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context,
                Map.of("diagnostics-whoami", "GET /whoami"))).doesNotThrowAnyException();
    }

    @Test void aRolePairedWithAuthenticationByConjunctionRemainsPersonOnly() throws Exception {
        var context = context();
        register(context, "/admin", Controller.class.getMethod("authenticatedAdminOnly"));
        register(context, "/grouped", Controller.class.getMethod("parenthesizedPersonOnlyConjunction"));

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .doesNotThrowAnyException();
    }

    @Test void failsWhenANamedExceptionDoesNotMatchAnMvcMapping() throws Exception {
        var context = context();
        register(context, "/service", Controller.class.getMethod("protectedRule"));

        assertThatThrownBy(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context,
                Map.of("removed-route", "POST /old")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("removed-route")
                .hasMessageContaining("does not match an MVC mapping");
    }

    private static StaticApplicationContext context() {
        var context = new StaticApplicationContext();
        var mappings = new RequestMappingHandlerMapping();
        mappings.setApplicationContext(context);
        mappings.afterPropertiesSet();
        context.getBeanFactory().registerSingleton("requestMappingHandlerMapping", mappings);
        return context;
    }

    private static void register(StaticApplicationContext context, String path, Method method) {
        RequestMappingHandlerMapping mappings = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        mappings.registerMapping(RequestMappingInfo.paths(path).methods(RequestMethod.GET).build(), new Controller(), method);
    }
}

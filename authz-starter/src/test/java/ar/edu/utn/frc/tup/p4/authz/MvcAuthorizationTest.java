package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;

class MvcAuthorizationTest {
    final AuthzProperties properties = new AuthzProperties();
    final ResourceOrgGuard guard = new ResourceOrgGuard(properties, SupportAccessChecker.denyAll(), new DecisionLogger());

    final ExampleController controller = new ExampleController(guard);

    MockMvc mvc(AuthzProperties.Mode mode) {
        properties.setMode(mode);
        var evaluator = new PermissionEvaluator(properties,
                new PermissionCache(TestFixtures::snapshot, new MutableClock(), properties.getCache()),
                LegacyAuthorization.headerRoles(), new DecisionLogger());
        var factory = new ProxyFactory(controller);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(new PermissionAdvisor(evaluator, properties.getHeaders()));
        return MockMvcBuilders.standaloneSetup(factory.getProxy())
                .setControllerAdvice(new AuthzExceptionHandler(new AuthzProblemFactory())).build();
    }
    @AfterEach void cleanup() { RequestContextHolder.resetRequestAttributes(); }

    @Test void controllerAnnotationEnforcesPermissionAndReturnsProblem403() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        mvc.perform(get("/resources/read").headers(headers())).andExpect(status().isOk());
        mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/access-denied"));
    }
    @Test void missingRowAndOrganizationMismatchHaveIdenticalGeneric404() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        controller.missingRow = true;
        var missing = mvc.perform(get("/resources/other").headers(headers())).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/route-not-found")).andReturn().getResponse();
        controller.missingRow = false;
        var mismatch = mvc.perform(get("/resources/other").headers(headers())).andExpect(status().isNotFound()).andReturn().getResponse();
        assertThat(mismatch.getContentAsString()).isEqualTo(missing.getContentAsString());
        assertThat(mismatch.getContentAsString()).doesNotContain(OTHER_ORG.toString());
    }
    @Test void missingContextReturns403ForPermissionAnd404ForGuardNever401() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        mvc.perform(get("/resources/read")).andExpect(status().isForbidden());
        mvc.perform(get("/guard-only")).andExpect(status().isNotFound());
    }
    @Test void offAndShadowPreserveLegacyRolePolicyAtController() throws Exception {
        for (var mode : new AuthzProperties.Mode[]{AuthzProperties.Mode.OFF, AuthzProperties.Mode.SHADOW}) {
            var mvc = mvc(mode);
            mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden());
            var admin = headers(); admin.set("X-User-Roles", "ADMIN");
            mvc.perform(get("/resources/write").headers(admin)).andExpect(status().isOk());
        }
    }
    private org.springframework.http.HttpHeaders headers() {
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-Principal-Type", "user");
        headers.set("X-User-Id", USER.toString());
        headers.set("X-Organization-Id", ORG.toString());
        headers.set("X-User-Roles", "STUDENT");
        return headers;
    }

    @RestController
    public static class ExampleController {
        private final ResourceOrgGuard guard;
        boolean missingRow;
        public ExampleController(ResourceOrgGuard guard) { this.guard = guard; }
        @GetMapping("/resources/{id}") @RequirePermission(value = "course.cohort.read", legacyRoles = "STUDENT")
        public String read(@PathVariable("id") String id) {
            if (missingRow || id.equals("missing")) { throw new ResourceNotFoundException(); }
            guard.require(id.equals("other") ? OTHER_ORG : ORG);
            return "ok";
        }
        @GetMapping("/resources/write") @RequirePermission(value = "course.cohort.write", legacyRoles = "ADMIN")
        public String write() { return "ok"; }
        @GetMapping("/guard-only") public String guardOnly() { guard.require(ORG); return "ok"; }
    }
}

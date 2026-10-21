package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class MvcAuthorizationTest {
    final AuthzProperties properties = new AuthzProperties();
    final ResourceOrgGuard guard = new ResourceOrgGuard(properties, SupportAccessChecker.denyAll(), new DecisionLogger());

    final ExampleController controller = new ExampleController(guard);

    MockMvc mvc(AuthzProperties.Mode mode) {
        return mvc(mode, new AuthzProblemFactory());
    }
    MockMvc mvc(AuthzProperties.Mode mode, AuthzProblemFactory problems) {
        return mvc(mode, new ProblemDetailAuthzErrorResponder(problems));
    }
    MockMvc mvc(AuthzProperties.Mode mode, AuthzErrorResponder errors) {
        properties.setMode(mode);
        var evaluator = new PermissionEvaluator(properties,
                new PermissionCache(TestFixtures::snapshot, new MutableClock(), properties.getCache()),
                LegacyAuthorization.headerRoles(), new DecisionLogger());
        controller.permissionEvaluator = evaluator;
        var factory = new ProxyFactory(controller);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(new PermissionAdvisor(evaluator, properties.getHeaders()));
        return MockMvcBuilders.standaloneSetup(factory.getProxy())
                .setControllerAdvice(new AuthzExceptionHandler(errors), new HostExceptionHandler()).build();
    }
    @AfterEach void cleanup() { RequestContextHolder.resetRequestAttributes(); }

    @Test void controllerAnnotationEnforcesPermissionAndReturnsProblem403() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        mvc.perform(get("/resources/read").headers(headers())).andExpect(status().isOk());
        mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/access-denied"));
        assertThat(controller.writeExecutions).isZero();
    }
    @Test void defaultResponderPreservesExactProblemDetailBodiesFor404And403() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        mvc.perform(get("/resources/missing").headers(headers())).andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"type":"https://tpi.utn.frc/errors/route-not-found","title":"Recurso no encontrado",
                         "status":404,"detail":"No encontramos lo que buscabas","instance":"/resources/missing"}
                        """, true));
        mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"type":"https://tpi.utn.frc/errors/access-denied","title":"Acceso denegado",
                         "status":403,"detail":"No tenés permiso para esta acción","instance":"/resources/write"}
                        """, true));
    }
    @Test void hostResponderReturnsItsCompleteBodiesFor404And403() throws Exception {
        var errors = new AuthzErrorResponder() {
            @Override public ResponseEntity<?> notFound() {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body(errorApi("resource_not_found", "Not Found", "Resource not found"));
            }
            @Override public ResponseEntity<?> denied() {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body(errorApi("permission_denied", "Forbidden", "Permission denied"));
            }
        };
        var mvc = mvc(AuthzProperties.Mode.ON, errors);
        mvc.perform(get("/resources/missing").headers(headers())).andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"code":"resource_not_found","params":{"resource":"resource"},"errors":[],
                         "request_id":"%s","timestamp":"2026-10-21T12:00:00Z","error":"Not Found",
                         "message":"Resource not found"}
                        """.formatted(REQUEST_ID), true));
        mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"code":"permission_denied","params":{"permission":"course.cohort.write"},
                         "errors":[{"field":"permission","message":"not allowed"}],
                         "request_id":"%s","timestamp":"2026-10-21T12:00:00Z","error":"Forbidden",
                         "message":"Permission denied"}
                        """.formatted(REQUEST_ID), true));
    }
    @Test void hostMissingRowAndAdaptedOrganization404HaveIdenticalCompleteProblems() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON, new AuthzProblemFactory() {
            @Override public ProblemDetail notFound() { return hostNotFound(); }
        });
        controller.hostMissingRow = true;
        var missing = mvc.perform(get("/resources/other").headers(headers())).andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Registro no encontrado"))
                .andExpect(jsonPath("$.detail").value("El registro solicitado no existe."))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/route-not-found"))
                .andExpect(jsonPath("$.instance").value("/resources/other"))
                .andExpect(jsonPath("$.request_id").value(REQUEST_ID))
                .andExpect(jsonPath("$.trace_id").value(TRACE)).andReturn().getResponse();
        controller.hostMissingRow = false;
        var mismatch = mvc.perform(get("/resources/other").headers(headers())).andExpect(status().isNotFound())
                .andReturn().getResponse();
        assertThat(mismatch.getStatus()).isEqualTo(missing.getStatus());
        assertThat(mismatch.getContentType()).isEqualTo(missing.getContentType());
        assertThat(mismatch.getContentAsString()).isEqualTo(missing.getContentAsString());
        assertThat(mismatch.getContentAsString()).doesNotContain(OTHER_ORG.toString());
    }

    @Test void shadowDenialDoesNotExecuteAndShadowAllowExecutesExactlyOnce() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.SHADOW);
        mvc.perform(get("/resources/write").headers(headers())).andExpect(status().isForbidden());
        assertThat(controller.writeExecutions).isZero();
        var admin = headers(); admin.set("X-User-Roles", "ADMIN");
        mvc.perform(get("/resources/write").headers(admin)).andExpect(status().isOk());
        assertThat(controller.writeExecutions).isEqualTo(1);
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
    @Test void delegatedServiceUsesItsScopeAndActorPermissionAndReturnsUniformCrossOrganization404() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        var service = headers();
        service.set("X-Principal-Type", "service");
        service.remove("X-User-Id");
        service.remove("X-Organization-Id");
        service.remove("X-User-Roles");
        service.set("X-Delegated-User", USER.toString());

        controller.typedOrganization = ORG;
        mvc.perform(get("/typed-resource").headers(service)).andExpect(status().isOk());

        controller.typedMissing = true;
        var missing = mvc.perform(get("/typed-resource").headers(service)).andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON)).andReturn().getResponse();
        controller.typedMissing = false;
        controller.typedOrganization = OTHER_ORG;
        var crossOrganization = mvc.perform(get("/typed-resource").headers(service)).andExpect(status().isNotFound())
                .andReturn().getResponse();
        assertThat(crossOrganization.getContentType()).isEqualTo(missing.getContentType());
        assertThat(crossOrganization.getContentAsString()).isEqualTo(missing.getContentAsString());
        assertThat(crossOrganization.getContentAsString()).doesNotContain(OTHER_ORG.toString());
    }
    @Test void clientSuppliedDelegatedUserDoesNotTurnAPersonRequestIntoAServiceCall() throws Exception {
        var mvc = mvc(AuthzProperties.Mode.ON);
        var person = headers();
        person.set("X-Delegated-User", USER.toString());
        controller.typedOrganization = OTHER_ORG;
        mvc.perform(get("/typed-resource").headers(person)).andExpect(status().isNotFound());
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
        headers.set("X-Request-Id", REQUEST_ID);
        headers.set("traceparent", PARENT);
        return headers;
    }

    private static Map<String, Object> errorApi(String code, String error, String message) {
        var params = code.equals("resource_not_found") ? Map.of("resource", "resource")
                : Map.of("permission", "course.cohort.write");
        var errors = code.equals("resource_not_found") ? List.of()
                : List.of(Map.of("field", "permission", "message", "not allowed"));
        return Map.of("code", code, "params", params, "errors", errors, "request_id", REQUEST_ID,
                "timestamp", "2026-10-21T12:00:00Z", "error", error, "message", message);
    }

    @RestController
    public static class ExampleController {
        private final ResourceOrgGuard guard;
        boolean missingRow;
        boolean hostMissingRow;
        boolean typedMissing;
        UUID typedOrganization = ORG;
        PermissionEvaluator permissionEvaluator;
        int writeExecutions;
        public ExampleController(ResourceOrgGuard guard) { this.guard = guard; }
        @GetMapping("/resources/{id}") @RequirePermission(value = "course.cohort.read", legacyRoles = "STUDENT")
        public String read(@PathVariable("id") String id) {
            if (hostMissingRow) { throw new HostMissingRowException(); }
            if (missingRow || id.equals("missing")) { throw new ResourceNotFoundException(); }
            guard.require(id.equals("other") ? OTHER_ORG : ORG);
            return "ok";
        }
        @GetMapping("/resources/write") @RequirePermission(value = "course.cohort.write", legacyRoles = "ADMIN")
        public String write() { writeExecutions++; return "ok"; }
        @GetMapping("/guard-only") public String guardOnly() { guard.require(ORG); return "ok"; }
        @GetMapping("/typed-resource") public String typedResource(HttpServletRequest request) {
            if (typedMissing) { throw new ResourceNotFoundException(); }
            var identity = AuthzIdentity.from(request, new AuthzProperties.Headers());
            CallerContext caller = "service".equals(request.getHeader("X-Principal-Type"))
                    ? CallerContext.service("course-service", Set.of("course.cohort.read"),
                    uuid(request.getHeader("X-Delegated-User")), identity)
                    : CallerContext.person(identity);
            if (caller.type() == CallerType.SERVICE) { caller.requireScope("course.cohort.read"); }
            var row = new OrganizationRow(typedOrganization);
            guard.require(caller, row, OrganizationRow::organizationId);
            if (caller.actsOnBehalfOfPerson()) {
                permissionEvaluator.requireDelegatedActor(caller, row.organizationId(), "course.cohort.read", false);
            }
            return "ok";
        }
        private static UUID uuid(String value) {
            try { return value == null ? null : UUID.fromString(value); }
            catch (IllegalArgumentException exception) { return null; }
        }
    }

    private record OrganizationRow(UUID organizationId) { }

    static final class HostMissingRowException extends RuntimeException { }

    @RestControllerAdvice
    static class HostExceptionHandler {
        @ExceptionHandler(HostMissingRowException.class)
        ResponseEntity<ProblemDetail> missingRow() {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(hostNotFound());
        }
    }

    // Represents an existing host contract shared by its handler and the integration adapter.
    private static ProblemDetail hostNotFound() {
        var request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        var identity = AuthzIdentity.current(new AuthzProperties.Headers());
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "El registro solicitado no existe.");
        problem.setTitle("Registro no encontrado");
        problem.setType(URI.create("https://tpi.utn.frc/errors/route-not-found"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("request_id", identity.requestId());
        problem.setProperty("trace_id", identity.traceId());
        return problem;
    }
}

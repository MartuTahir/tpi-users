package ar.edu.utn.frc.tup.p4.authz;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Test utility that checks real MVC mappings for service-reachable permission rules. */
public final class ServiceEndpointArchitecture {
    private ServiceEndpointArchitecture() { }

    /**
     * Fails if a mapped endpoint reachable through a service scope or service role lacks @RequirePermission
     * with at least one serviceScopes entry. Exception names map to exact {@code "METHOD /path-pattern"} mappings.
     */
    public static void assertServiceScopesDeclared(ApplicationContext context, Map<String, String> namedExceptions) {
        java.util.Objects.requireNonNull(context, "context");
        Map<String, String> exceptions = namedExceptions == null ? Map.of() : Map.copyOf(namedExceptions);
        List<String> violations = new ArrayList<>();
        Set<String> mappedRoutes = new HashSet<>();
        Set<String> exemptRoutes = new HashSet<>(exceptions.values());
        var mappings = context.getBeansOfType(RequestMappingHandlerMapping.class).values();
        if (mappings.isEmpty()) { violations.add("No Spring MVC handler mappings are registered"); }
        for (RequestMappingHandlerMapping mapping : mappings) {
            for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
                RequestMappingInfo request = entry.getKey();
                HandlerMethod handler = entry.getValue();
                Set<String> paths = request.getPatternValues();
                Set<RequestMethod> methods = request.getMethodsCondition().getMethods();
                Set<String> httpMethods = methods.isEmpty() ? Set.of("*")
                        : methods.stream().map(Enum::name).collect(java.util.stream.Collectors.toSet());
                Set<String> routes = new HashSet<>();
                for (String path : paths) {
                    for (String httpMethod : httpMethods) {
                        String route = httpMethod + " " + path;
                        mappedRoutes.add(route);
                        routes.add(route);
                    }
                }
                String expression = PreAuthorizeSupport.expression(handler.getMethod(), handler.getBeanType());
                if (!PreAuthorizeSupport.admitsService(expression)) { continue; }

                RequirePermission rule = permission(handler.getMethod(), handler.getBeanType());
                for (String route : routes) {
                    if (exemptRoutes.contains(route)) { continue; }
                    if (rule == null || rule.serviceScopes().length == 0) {
                        violations.add(route + " is service-reachable but has no @RequirePermission serviceScopes");
                    }
                }
            }
        }
        for (Map.Entry<String, String> exception : exceptions.entrySet()) {
            if (exception.getKey() == null || exception.getKey().isBlank()
                    || exception.getValue() == null || exception.getValue().isBlank()) {
                violations.add("Named service access exceptions require a name and exact mapped route: " + exception);
            } else if (!mappedRoutes.contains(exception.getValue())) {
                violations.add("Named service access exception '" + exception.getKey()
                        + "' does not match an MVC mapping: " + exception.getValue());
            }
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Service endpoint architecture violations: " + violations);
        }
    }

    private static RequirePermission permission(Method method, Class<?> targetClass) {
        Method specific = AopUtils.getMostSpecificMethod(method, targetClass);
        RequirePermission found = AnnotatedElementUtils.findMergedAnnotation(specific, RequirePermission.class);
        if (found == null && specific != method) {
            found = AnnotatedElementUtils.findMergedAnnotation(method, RequirePermission.class);
        }
        return found == null ? AnnotatedElementUtils.findMergedAnnotation(targetClass, RequirePermission.class) : found;
    }
}

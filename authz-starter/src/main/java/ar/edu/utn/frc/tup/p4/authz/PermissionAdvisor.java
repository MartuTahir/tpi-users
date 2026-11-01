package ar.edu.utn.frc.tup.p4.authz;

import java.lang.reflect.Method;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;

public final class PermissionAdvisor extends DefaultPointcutAdvisor {
    public PermissionAdvisor(PermissionEvaluator evaluator, AuthzProperties.Headers headers) {
        super(new StaticMethodMatcherPointcut() {
            @Override
            public boolean matches(Method method, Class<?> targetClass) {
                return java.lang.reflect.Modifier.isPublic(method.getModifiers())
                        && method.getDeclaringClass() != Object.class && annotation(method, targetClass) != null;
            }
        }, (MethodInterceptor) invocation -> {
            Class<?> target = AopUtils.getTargetClass(invocation.getThis());
            RequirePermission rule = annotation(invocation.getMethod(), target);
            evaluator.require(AuthzIdentity.current(headers), rule.value(), rule.legacyRoles(), rule.sensitive(),
                    rule.serviceScopes());
            return invocation.proceed();
        });
        // Run before the host's default method-security advisor so shadow always observes the role decision.
        setOrder(0);
    }

    private static RequirePermission annotation(Method method, Class<?> target) {
        var specific = AopUtils.getMostSpecificMethod(method, target);
        var found = AnnotatedElementUtils.findMergedAnnotation(specific, RequirePermission.class);
        if (found == null) { found = AnnotatedElementUtils.findMergedAnnotation(method, RequirePermission.class); }
        return found == null ? AnnotatedElementUtils.findMergedAnnotation(target, RequirePermission.class) : found;
    }
}

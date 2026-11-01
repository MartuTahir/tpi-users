package ar.edu.utn.frc.tup.p4.authz;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Checks every {@link RequirePermission} when the application starts, so a typo fails the boot and not the first
 * request. Permission codes used by people must be in the generated catalogue; service-only methods are validated
 * against their declared service scopes instead.
 */
final class AnnotationValidator implements SmartInitializingSingleton {
    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$");
    private static final Pattern CODE_IN_FILE = Pattern.compile("\"code\"\\s*:\\s*\"([^\"\\\\]+)\"");

    private final ListableBeanFactory beans;
    private final AuthzProperties properties;

    AnnotationValidator(ListableBeanFactory beans, AuthzProperties properties) {
        this.beans = beans;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        Set<String> catalogue = catalogue();
        Set<String> malformed = new TreeSet<>();
        Set<String> unknown = new TreeSet<>();
        Set<String> invalidServiceScopes = new TreeSet<>();
        Set<String> mismatchedServiceScopes = new TreeSet<>();
        for (String name : beans.getBeanDefinitionNames()) {
            Class<?> type = beans.getType(name, false);
            if (type == null || type.getName().startsWith("org.springframework.") || type.getName().startsWith("java.")) {
                continue;
            }
            Class<?> userClass = ClassUtils.getUserClass(type);
            Set<String> codes = new HashSet<>();
            Set<String> catalogueRequiredCodes = new HashSet<>();
            RequirePermission onClass = AnnotatedElementUtils.findMergedAnnotation(userClass, RequirePermission.class);
            if (onClass != null) {
                codes.add(onClass.value());
                catalogueRequiredCodes.add(onClass.value());
            }
            ReflectionUtils.doWithMethods(userClass, method -> {
                RequirePermission onMethod = AnnotatedElementUtils.findMergedAnnotation(method, RequirePermission.class);
                if (onMethod != null) {
                    codes.add(onMethod.value());
                }
                RequirePermission rule = onMethod == null
                        ? AnnotatedElementUtils.findMergedAnnotation(userClass, RequirePermission.class) : onMethod;
                if (rule != null) {
                    Set<String> declaredScopes = new HashSet<>();
                    for (String scope : rule.serviceScopes()) {
                        if (scope == null || scope.isBlank() || PreAuthorizeSupport.isServiceRole(scope)) {
                            invalidServiceScopes.add(userClass.getSimpleName() + "." + method.getName());
                        } else {
                            declaredScopes.add(scope);
                        }
                    }
                    String expression = PreAuthorizeSupport.expression(method, userClass);
                    Set<String> preAuthorizeScopes = PreAuthorizeSupport.scopes(expression);
                    if (!preAuthorizeScopes.isEmpty() && !preAuthorizeScopes.containsAll(declaredScopes)) {
                        Set<String> missing = new TreeSet<>(declaredScopes);
                        missing.removeAll(preAuthorizeScopes);
                        mismatchedServiceScopes.add(userClass.getSimpleName() + "." + method.getName()
                                + " declares " + missing + " outside @PreAuthorize scopes " + preAuthorizeScopes);
                    }
                    if (onMethod != null && !PreAuthorizeSupport.usesOnlyDeclaredServiceScopes(
                            expression, declaredScopes)) {
                        catalogueRequiredCodes.add(onMethod.value());
                    }
                }
            });
            for (String code : codes) {
                String where = userClass.getSimpleName() + ": " + code;
                if (!CODE.matcher(code).matches()) {
                    malformed.add(where);
                } else if (catalogue != null && catalogueRequiredCodes.contains(code) && !catalogue.contains(code)) {
                    unknown.add(where);
                }
            }
        }
        if (!malformed.isEmpty() || !unknown.isEmpty() || !invalidServiceScopes.isEmpty()
                || !mismatchedServiceScopes.isEmpty()) {
            throw new IllegalStateException("Invalid @RequirePermission. Not service.entity.action: " + malformed
                    + ". Not in the catalogue: " + unknown
                    + ". Invalid serviceScopes (blank or role names): " + invalidServiceScopes
                    + ". serviceScopes outside @PreAuthorize scopes: " + mismatchedServiceScopes);
        }
    }

    private Set<String> catalogue() {
        String path = properties.getCatalogPath();
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            String content = Files.readString(Path.of(path), StandardCharsets.UTF_8);
            Set<String> codes = new HashSet<>();
            var matcher = CODE_IN_FILE.matcher(content);
            while (matcher.find()) {
                codes.add(matcher.group(1));
            }
            return codes;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the permission catalogue at " + path, e);
        }
    }
}

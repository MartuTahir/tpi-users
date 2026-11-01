package ar.edu.utn.frc.tup.p4.authz;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.aop.support.AopUtils;

/** Reads Spring Security's optional @PreAuthorize annotation without adding a Spring Security dependency. */
final class PreAuthorizeSupport {
    private static final String PRE_AUTHORIZE = "org.springframework.security.access.prepost.PreAuthorize";
    private static final Pattern AUTHORITY_CALL = Pattern.compile("\\bhas(?:Any)?Authority\\s*\\(([^)]*)\\)");
    private static final Pattern ROLE_CALL = Pattern.compile("\\bhas(?:Any)?Role\\s*\\(([^)]*)\\)");
    private static final Pattern STRING_LITERAL = Pattern.compile("'([^']*)'|\"([^\"]*)\"");
    private static final Pattern SCOPE = Pattern.compile("[a-zA-Z][a-zA-Z0-9._:-]*\\.[a-zA-Z0-9._:-]+");
    private static final Set<String> SERVICE_ROLES = Set.of("MS", "ROLE_MS", "SERVICE", "ROLE_SERVICE",
            "SERVICE_CLIENT", "ROLE_SERVICE_CLIENT", "SERVICE_ROLE", "ROLE_SERVICE_ROLE");

    private PreAuthorizeSupport() { }

    static String expression(Method method, Class<?> targetClass) {
        Method specific = AopUtils.getMostSpecificMethod(method, targetClass);
        String value = annotationValue(specific, new HashSet<>());
        if (value == null && specific != method) { value = annotationValue(method, new HashSet<>()); }
        if (value == null) { value = annotationValue(targetClass, new HashSet<>()); }
        return value;
    }

    static Set<String> scopes(String expression) {
        if (expression == null || expression.isBlank()) { return Set.of(); }
        Set<String> scopes = new HashSet<>();
        Matcher calls = AUTHORITY_CALL.matcher(expression);
        while (calls.find()) {
            Matcher literals = STRING_LITERAL.matcher(calls.group(1));
            while (literals.find()) {
                String value = literals.group(1) == null ? literals.group(2) : literals.group(1);
                if (SCOPE.matcher(value).matches()) { scopes.add(value); }
            }
        }
        return Set.copyOf(scopes);
    }

    private static final Pattern NEGATED_CALL =
            Pattern.compile("!\\s*has(?:Any)?(?:Role|Authority)\\s*\\([^)]*\\)");
    private static final Pattern GENERIC_CALL = Pattern.compile("\\b(?:isAuthenticated|permitAll)\\s*\\(\\s*\\)");

    private static final Pattern ANY_ROLE_OR_AUTHORITY_CALL =
            Pattern.compile("(!|\\bnot\\b)?\\s*has(?:Any)?(?:Role|Authority)\\s*\\(([^)]*)\\)");

    static boolean admitsService(String expression) {
        if (expression == null || expression.isBlank()) { return false; }
        if (excludesServiceRole(expression)) { return false; }
        // A negated role guard such as !hasRole('MS') excludes services; it never admits them.
        String positive = NEGATED_CALL.matcher(expression).replaceAll("");
        if (!scopes(positive).isEmpty()) { return true; }
        if (containsServiceRole(ROLE_CALL, positive) || containsServiceRole(AUTHORITY_CALL, positive)) {
            return true;
        }
        // isAuthenticated() and permitAll() are satisfied by a gateway-authenticated service principal too.
        // Fail closed: the route is service-reachable unless it is a pure conjunction (no "or") that also
        // requires a positive, non-service role or authority, which is the only proven person-only shape.
        // A negated guard such as "and !hasRole('ADMIN')" or a second generic call proves nothing.
        if (!GENERIC_CALL.matcher(positive).find()) { return false; }
        return !isProvenPersonOnlyConjunction(positive);
    }

    /**
     * True when the expression is a pure conjunction (no "or", no unknown forms) in which one conjunct negates
     * a service role, such as {@code isAuthenticated() and !hasRole('MS')}: a service principal always carries
     * that role, so the whole conjunction is false for it.
     */
    private static boolean excludesServiceRole(String expression) {
        Matcher calls = ANY_ROLE_OR_AUTHORITY_CALL.matcher(expression);
        boolean negatesServiceRole = false;
        while (calls.find()) {
            if (calls.group(1) != null && containsServiceLiteral(calls.group(2))) {
                negatesServiceRole = true;
            }
        }
        if (!negatesServiceRole) { return false; }
        String residue = ANY_ROLE_OR_AUTHORITY_CALL.matcher(expression).replaceAll("");
        residue = GENERIC_CALL.matcher(residue).replaceAll("");
        return residue.replaceAll("\\band\\b|&&|[()\\s]", "").isEmpty();
    }

    private static boolean containsServiceLiteral(String arguments) {
        Matcher literals = STRING_LITERAL.matcher(arguments);
        while (literals.find()) {
            String value = literals.group(1) == null ? literals.group(2) : literals.group(1);
            if (isServiceRole(value)) { return true; }
        }
        return false;
    }

    /**
     * True only when the whole expression is generic calls and positive role/authority calls joined by
     * "and" / "&&" (parentheses allowed) with at least one role or authority. Anything left over, such as
     * "not", "==", "or" or an unknown call, is not proven and the route is treated as service-reachable.
     */
    private static boolean isProvenPersonOnlyConjunction(String positiveExpression) {
        if (!ROLE_CALL.matcher(positiveExpression).find() && !AUTHORITY_CALL.matcher(positiveExpression).find()) {
            return false;
        }
        String residue = ROLE_CALL.matcher(positiveExpression).replaceAll("");
        residue = AUTHORITY_CALL.matcher(residue).replaceAll("");
        residue = GENERIC_CALL.matcher(residue).replaceAll("");
        return residue.replaceAll("\\band\\b|&&|[()\\s]", "").isEmpty();
    }

    static boolean usesOnlyDeclaredServiceScopes(String expression, Set<String> declaredScopes) {
        if (expression == null || expression.isBlank() || declaredScopes.isEmpty()
                || NEGATED_CALL.matcher(expression).find()) {
            return false;
        }
        Set<String> expressionScopes = scopes(expression);
        if (expressionScopes.isEmpty() || !declaredScopes.containsAll(expressionScopes)
                || !expressionScopes.containsAll(declaredScopes)) {
            return false;
        }
        String withoutAuthorities = stripCalls(expression, AUTHORITY_CALL, declaredScopes);
        if (withoutAuthorities == null) {
            return false;
        }
        String withoutRoles = stripCalls(withoutAuthorities, ROLE_CALL, SERVICE_ROLES);
        if (withoutRoles == null) {
            return false;
        }
        return withoutRoles.replaceAll("\\b(?:and|or)\\b|&&|\\|\\||[()\\s]", "").isEmpty();
    }

    private static String stripCalls(String expression, Pattern pattern, Set<String> allowedValues) {
        Matcher calls = pattern.matcher(expression);
        StringBuffer result = new StringBuffer();
        while (calls.find()) {
            Matcher literals = STRING_LITERAL.matcher(calls.group(1));
            int count = 0;
            while (literals.find()) {
                String value = literals.group(1) == null ? literals.group(2) : literals.group(1);
                if (!allowedValues.contains(value)) {
                    return null;
                }
                count++;
            }
            if (count == 0) {
                return null;
            }
            calls.appendReplacement(result, "");
        }
        calls.appendTail(result);
        return result.toString();
    }

    static boolean isServiceRole(String authority) {
        return authority != null && SERVICE_ROLES.contains(authority.toUpperCase(java.util.Locale.ROOT));
    }

    private static boolean containsServiceRole(Pattern pattern, String expression) {
        Matcher calls = pattern.matcher(expression);
        while (calls.find()) {
            Matcher literals = STRING_LITERAL.matcher(calls.group(1));
            while (literals.find()) {
                String value = literals.group(1) == null ? literals.group(2) : literals.group(1);
                if (isServiceRole(value)) { return true; }
            }
        }
        return false;
    }

    private static String annotationValue(java.lang.reflect.AnnotatedElement element, Set<Class<?>> seen) {
        if (element == null) { return null; }
        for (Annotation annotation : element.getAnnotations()) {
            Class<? extends Annotation> annotationType = annotation.annotationType();
            if (annotationType.getName().equals(PRE_AUTHORIZE)) {
                try {
                    return (String) annotationType.getMethod("value").invoke(annotation);
                } catch (ReflectiveOperationException exception) {
                    throw new IllegalStateException("Cannot read @PreAuthorize value", exception);
                }
            }
            if (seen.add(annotationType) && !annotationType.getName().startsWith("java.lang.annotation.")) {
                String nested = annotationValue(annotationType, seen);
                if (nested != null) { return nested; }
            }
        }
        return null;
    }
}

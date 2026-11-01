package ar.edu.utn.frc.tup.p4.authz;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Only gateway headers and existing correlation context are read; never request bodies. */
public record AuthzIdentity(UUID userId, UUID organizationId, Set<String> roles, boolean excluded,
                            boolean valid, String traceId, String requestId, String traceparent,
                            String principalType, Set<String> serviceScopes) {
    public AuthzIdentity {
        roles = Set.copyOf(roles);
        serviceScopes = Set.copyOf(serviceScopes);
    }

    /** Source-compatible constructor for hosts that create person identities directly. */
    public AuthzIdentity(UUID userId, UUID organizationId, Set<String> roles, boolean excluded,
                         boolean valid, String traceId, String requestId, String traceparent) {
        this(userId, organizationId, roles, excluded, valid, traceId, requestId, traceparent,
                valid ? "user" : null, Set.of());
    }

    public static AuthzIdentity current(AuthzProperties.Headers headers) {
        var attributes = RequestContextHolder.getRequestAttributes();
        return from(attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null, headers);
    }

    public static AuthzIdentity from(HttpServletRequest request, AuthzProperties.Headers headers) {
        if (request == null) {
            return new AuthzIdentity(null, null, Set.of(), false, false, null, null, null, null, Set.of());
        }
        String type = request.getHeader(headers.getPrincipalType());
        boolean excluded = "service".equals(type) || "assessment".equals(type);
        String user = request.getHeader(headers.getUserId());
        String org = request.getHeader(headers.getOrganizationId());
        UUID userId = uuid(user);
        UUID orgId = uuid(org);
        boolean valid = "user".equals(type) && userId != null && (org == null || orgId != null);
        String rolesHeader = request.getHeader(headers.getRoles());
        Set<String> roles = rolesHeader == null ? Set.of() : Arrays.stream(rolesHeader.split(","))
                .map(String::trim).collect(Collectors.toUnmodifiableSet());
        String scopesHeader = request.getHeader(headers.getServiceScopes());
        Set<String> serviceScopes = scopesHeader == null ? Set.of() : Arrays.stream(scopesHeader.split("[,\\s]+"))
                .map(String::trim).filter(scope -> !scope.isEmpty() && !PreAuthorizeSupport.isServiceRole(scope))
                .collect(Collectors.toUnmodifiableSet());
        String parent = validTraceparent(request.getHeader(headers.getTraceparent()));
        String trace = parent == null ? MDC.get("traceId") : parent.substring(3, 35);
        if (trace != null && (!trace.matches("[0-9a-f]{32}") || trace.matches("0{32}"))) { trace = null; }
        String requestId = request.getHeader(headers.getRequestId());
        if (requestId == null) { requestId = MDC.get("requestId"); }
        // Correlation ids are identifiers, never arbitrary client-controlled text.
        if (!validRequestId(requestId)) { requestId = null; }
        return new AuthzIdentity(userId, orgId, roles, excluded, valid, trace, requestId, parent, type, serviceScopes);
    }

    public boolean isService() { return "service".equals(principalType); }

    public boolean isAssessment() { return "assessment".equals(principalType); }

    static boolean validRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}");
    }

    static String validTraceparent(String value) {
        if (value == null || !value.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")
                || value.substring(3, 35).matches("0{32}") || value.substring(36, 52).matches("0{16}")) {
            return null;
        }
        return value;
    }

    private static UUID uuid(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) { return null; }
        return UUID.fromString(value);
    }
}

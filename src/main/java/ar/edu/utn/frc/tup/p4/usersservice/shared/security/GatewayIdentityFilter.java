package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ProblemJsonWriter;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;

/**
 * DEC-08 - users-service does NOT validate the JWT: its Authentication comes
 * EXCLUSIVELY from the X-* headers injected by the gateway. They are trusted
 * only because this service's port is NOT published (U11 / DEC-40) and the
 * gateway strips incoming X-* headers before injecting its own. Publish the
 * port and this filter becomes a complete security hole.
 */
@Component
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class GatewayIdentityFilter extends OncePerRequestFilter {

    /** Principal type of a person, as sent by the gateway. */
    private static final String USER_PRINCIPAL = "user";

    /** Principal type of a service client, as sent by the gateway. */
    private static final String SERVICE_PRINCIPAL = "service";

    /**
     * Query parameter a service uses to assert the organization of its call
     * (platform contract P9, the same one Courses applies in OrganizationScope).
     */
    public static final String ORGANIZATION_PARAM = "organization_id";

    /** Logger recording only the service id of a rejected organization assertion. */
    private static final Logger LOG = LoggerFactory.getLogger(GatewayIdentityFilter.class);

    /** Maximum length of a value copied to a log or an error message. */
    private static final int MAX_LOG_VALUE_LENGTH = 64;

    /** A service may assert its organization at most once. */
    private static final int SINGLE_ORGANIZATION_ASSERTION = 1;

    /** Writes RFC 7807 errors for rejected organization assertions. */
    private final ProblemJsonWriter problems;

    /** Classifies routes by the organization context they require. */
    private final OrganizationRouteClassifier routes;

    /** Creates the filter with production collaborators. */
    public GatewayIdentityFilter() {
        this(new ProblemJsonWriter(new ObjectMapper(), Clock.systemUTC()), new OrganizationRouteClassifier());
    }

    /**
     * Creates the filter.
     *
     * @param problemWriter writes RFC 7807 errors
     * @param routeClassifier classifies routes by organization context
     */
    @Autowired
    public GatewayIdentityFilter(ProblemJsonWriter problemWriter, OrganizationRouteClassifier routeClassifier) {
        this.problems = problemWriter;
        this.routes = routeClassifier;
    }

    /**
     * Authenticates the request from the gateway headers, if present.
     *
     * @param req the incoming request
     * @param res the response
     * @param chain the rest of the filter chain
     */
    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest req,
                                    @NonNull HttpServletResponse res,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String principalType = req.getHeader(IdentityHeaders.PRINCIPAL_TYPE);

        if (USER_PRINCIPAL.equals(principalType)) {
            if (queryMismatch(req, res)) {
                return;
            }
            authenticate(new GatewayPrincipal(USER_PRINCIPAL,
                            UUID.fromString(req.getHeader(IdentityHeaders.USER_ID)), null,
                            req.getHeader(IdentityHeaders.SESSION_ID), organizationIdFrom(req)),
                    rolesFrom(req.getHeader(IdentityHeaders.USER_ROLES)));
        } else if (SERVICE_PRINCIPAL.equals(principalType) && !authenticateService(req, res)) {
            return;
        }
        // Third case: no headers -> public route.
        // It does not authenticate and does not fail.

        chain.doFilter(req, res);
    }

    /** Authenticates service identity when the organization matches the query.
     * @param req the incoming request
     * @param response response for a typed organization rejection
     * @return true after authentication, false after writing a rejection
     */
    private boolean authenticateService(HttpServletRequest req, HttpServletResponse response) throws IOException {
        String serviceId = req.getHeader(IdentityHeaders.SERVICE_ID);
        if (routes.classify(req.getRequestURI()) == OrganizationRouteClass.SERVICE_TENANT
                && (req.getHeader(IdentityHeaders.ORGANIZATION_ID) == null
                || req.getHeader(IdentityHeaders.ORGANIZATION_ID).isBlank())) {
            problems.write(req, response, UsersErrorCode.ORGANIZATION_REQUIRED,
                    "Organization required", "A signed X-Organization-Id header is required for this route.", null);
            return false;
        }
        UUID headerOrganization;
        try {
            headerOrganization = organizationIdFrom(req);
        } catch (IllegalArgumentException invalid) {
            LOG.warn("Service organization assertion rejected: service={} reason=invalid-uuid", safe(serviceId));
            writeOrganizationMismatch(req, response);
            return false;
        }
        String[] assertedValues = req.getParameterValues(ORGANIZATION_PARAM);
        if (assertedValues != null && assertedValues.length != 1) {
            writeInvalidOrganizationQuery(req, response);
            return false;
        }
        UUID assertedOrganization = null;
        if (assertedValues != null) {
            try {
                assertedOrganization = parse(assertedValues[0]);
                if (assertedOrganization == null) {
                    throw new IllegalArgumentException("Missing organization id value");
                }
            } catch (IllegalArgumentException invalid) {
                writeInvalidOrganizationQuery(req, response);
                return false;
            }
        }
        if (assertedOrganization != null && !assertedOrganization.equals(headerOrganization)) {
            LOG.warn("Service organization assertion rejected: service={} reason=header-mismatch", safe(serviceId));
            writeOrganizationMismatch(req, response);
            return false;
        }
        authenticate(new GatewayPrincipal(SERVICE_PRINCIPAL, null, serviceId, null, headerOrganization),
                scopesFrom(req.getHeader(IdentityHeaders.SERVICE_SCOPES)));
        return true;
    }

    private boolean queryMismatch(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String[] assertedValues = request.getParameterValues(ORGANIZATION_PARAM);
        if (assertedValues == null) {
            return false;
        }
        if (assertedValues.length != SINGLE_ORGANIZATION_ASSERTION) {
            writeInvalidOrganizationQuery(request, response);
            return true;
        }
        try {
            UUID queryOrganization = parse(assertedValues[0]);
            if (queryOrganization == null) {
                writeInvalidOrganizationQuery(request, response);
                return true;
            }
            UUID headerOrganization = organizationIdFrom(request);
            if (queryOrganization == null || !queryOrganization.equals(headerOrganization)) {
                writeOrganizationMismatch(request, response);
                return true;
            }
            return false;
        } catch (IllegalArgumentException invalid) {
            writeInvalidOrganizationQuery(request, response);
            return true;
        }
    }

    private void writeInvalidOrganizationQuery(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        problems.write(request, response, UsersErrorCode.VALIDATION_ERROR,
                "Invalid request", "organization_id must be a UUID supplied once.", null);
    }

    private void writeOrganizationMismatch(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        problems.write(request, response, UsersErrorCode.ORGANIZATION_MISMATCH,
                "Organization mismatch", "The organization_id query parameter differs from the signed header.", null);
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value.replaceAll("[^A-Za-z0-9._-]", "_").substring(0,
                Math.min(MAX_LOG_VALUE_LENGTH, value.length()));
    }

    private void authenticate(GatewayPrincipal principal, List<GrantedAuthority> authorities) {
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /**
     * Person roles: all prefixed with ROLE_ so that hasRole(...) matches.
     *
     * @param header the comma-separated roles header
     * @return the role authorities
     */
    private List<GrantedAuthority> rolesFrom(String header) {
        return parts(header).stream()
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
    }

    /**
     * DEC-05: the header reads "MS,users.profile.read". MS is a ROLE -> ROLE_MS.
     * Scopes are bare AUTHORITIES -> hasAuthority('users.profile.read').
     *
     * @param header the comma-separated scopes header
     * @return the scope authorities
     */
    private List<GrantedAuthority> scopesFrom(String header) {
        return parts(header).stream()
                .<GrantedAuthority>map(s -> new SimpleGrantedAuthority("MS".equals(s) ? "ROLE_MS" : s))
                .toList();
    }

    private List<String> parts(String header) {
        if (header == null || header.isBlank()) {
            return List.of();
        }
        return Arrays.stream(header.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private UUID organizationIdFrom(HttpServletRequest request) {
        return parse(request.getHeader(IdentityHeaders.ORGANIZATION_ID));
    }

    private static UUID parse(String organizationId) {
        return organizationId == null || organizationId.isBlank() ? null : UUID.fromString(organizationId.trim());
    }
}

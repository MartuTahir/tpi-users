package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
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
            authenticate(new GatewayPrincipal(USER_PRINCIPAL,
                            UUID.fromString(req.getHeader(IdentityHeaders.USER_ID)), null,
                            req.getHeader(IdentityHeaders.SESSION_ID), organizationIdFrom(req)),
                    rolesFrom(req.getHeader(IdentityHeaders.USER_ROLES)));
        } else if (SERVICE_PRINCIPAL.equals(principalType)) {
            authenticateService(req);
        }
        // Third case: no headers -> public route.
        // It does not authenticate and does not fail.

        chain.doFilter(req, res);
    }

    /**
     * P9: the gateway strips {@code X-Organization-Id} for service tokens, so a
     * service asserts its organization with {@code ?organization_id=}. A value
     * that is not a UUID, or that contradicts an organization header, leaves the
     * request unauthenticated instead of silently falling back to TUP.
     *
     * @param req the incoming request
     */
    private void authenticateService(HttpServletRequest req) {
        String serviceId = req.getHeader(IdentityHeaders.SERVICE_ID);
        UUID headerOrganization;
        UUID assertedOrganization;
        try {
            headerOrganization = organizationIdFrom(req);
            assertedOrganization = parse(req.getParameter(ORGANIZATION_PARAM));
        } catch (IllegalArgumentException invalid) {
            LOG.warn("Service organization assertion rejected: service={} reason=invalid-uuid", serviceId);
            return;
        }
        if (headerOrganization != null && assertedOrganization != null
                && !headerOrganization.equals(assertedOrganization)) {
            LOG.warn("Service organization assertion rejected: service={} reason=header-mismatch", serviceId);
            return;
        }
        UUID organizationId = headerOrganization != null ? headerOrganization : assertedOrganization;
        authenticate(new GatewayPrincipal(SERVICE_PRINCIPAL, null, serviceId, null, organizationId),
                scopesFrom(req.getHeader(IdentityHeaders.SERVICE_SCOPES)));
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

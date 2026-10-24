package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GatewayIdentityFilterTest {

    private final GatewayIdentityFilter filter = new GatewayIdentityFilter();

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    private Authentication run(MockHttpServletRequest req) throws Exception {
        filter.doFilter(req, new MockHttpServletResponse(), mock(FilterChain.class));
        return SecurityContextHolder.getContext().getAuthentication();
    }

    @Test
    void a_person_with_comma_separated_roles_and_no_spaces() throws Exception {
        UUID id = UUID.randomUUID();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
        req.addHeader(IdentityHeaders.USER_ID, id.toString());
        req.addHeader(IdentityHeaders.USER_ROLES, "STUDENT,PROFESSOR");
        req.addHeader(IdentityHeaders.SESSION_ID, "sid-1");

        Authentication auth = run(req);

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_STUDENT", "ROLE_PROFESSOR");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).id()).isEqualTo(id);
        assertThat(((GatewayPrincipal) auth.getPrincipal()).sessionId()).isEqualTo("sid-1");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).isPerson()).isTrue();
    }

    @Test
    void a_service_with_MS_among_its_scopes_maps_it_to_ROLE_MS_and_the_rest_to_authorities() throws Exception {
        // DEC-05: "MS,users.profile.read". MS goes in as ROLE_ so that
        // hasRole('MS') matches; scopes go in as bare authorities so that
        // hasAuthority('users.profile.read') matches.
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
        req.addHeader(IdentityHeaders.SERVICE_ID, "courses-service");
        req.addHeader(IdentityHeaders.SERVICE_SCOPES, "MS,users.profile.read");
        UUID organizationId = UUID.randomUUID();
        req.addHeader(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());

        Authentication auth = run(req);

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_MS", "users.profile.read");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).serviceId()).isEqualTo("courses-service");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).organizationId()).isEqualTo(organizationId);
        assertThat(((GatewayPrincipal) auth.getPrincipal()).isPerson()).isFalse();
    }

    @Test
    void no_headers_produces_no_Authentication() throws Exception {
        // Third case: a public route. It is not an error; it simply does not authenticate.
        assertThat(run(new MockHttpServletRequest())).isNull();
    }

    @Test
    void headers_with_spaces_are_parsed_all_the_same() throws Exception {
        // Defensive: the contract says comma with no space, but one extra space
        // must not silently break authorization.
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
        req.addHeader(IdentityHeaders.USER_ID, UUID.randomUUID().toString());
        req.addHeader(IdentityHeaders.USER_ROLES, "STUDENT, PROFESSOR");

        assertThat(run(req).getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_STUDENT", "ROLE_PROFESSOR");
    }

    private static MockHttpServletRequest serviceRequest() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
        req.addHeader(IdentityHeaders.SERVICE_ID, "notifications-service");
        req.addHeader(IdentityHeaders.SERVICE_SCOPES, "MS,users.directory.by-ids");
        return req;
    }

    @Test
    void a_service_asserts_its_organization_with_the_organization_id_query_parameter() throws Exception {
        // P9: the gateway strips X-Organization-Id for service tokens, so the
        // query parameter is the only way a service names its organization.
        UUID organizationId = UUID.randomUUID();
        MockHttpServletRequest req = serviceRequest();
        req.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, organizationId.toString());

        GatewayPrincipal principal = (GatewayPrincipal) run(req).getPrincipal();

        assertThat(principal.isService()).isTrue();
        assertThat(principal.organizationId()).isEqualTo(organizationId);
    }

    @Test
    void a_service_without_the_parameter_keeps_no_organization_context() throws Exception {
        GatewayPrincipal principal = (GatewayPrincipal) run(serviceRequest()).getPrincipal();

        assertThat(principal.organizationId()).isNull();
    }

    @Test
    void a_service_with_an_invalid_organization_id_is_not_authenticated() throws Exception {
        MockHttpServletRequest req = serviceRequest();
        req.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, "not-a-uuid");

        assertThat(run(req)).isNull();
    }

    @Test
    void a_service_whose_parameter_contradicts_the_organization_header_is_not_authenticated() throws Exception {
        MockHttpServletRequest req = serviceRequest();
        req.addHeader(IdentityHeaders.ORGANIZATION_ID, UUID.randomUUID().toString());
        req.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, UUID.randomUUID().toString());

        assertThat(run(req)).isNull();
    }

    @Test
    void a_person_cannot_choose_an_organization_with_the_query_parameter() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
        req.addHeader(IdentityHeaders.USER_ID, UUID.randomUUID().toString());
        req.addHeader(IdentityHeaders.USER_ROLES, "STUDENT");
        req.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, UUID.randomUUID().toString());

        assertThat(((GatewayPrincipal) run(req).getPrincipal()).organizationId()).isNull();
    }
}

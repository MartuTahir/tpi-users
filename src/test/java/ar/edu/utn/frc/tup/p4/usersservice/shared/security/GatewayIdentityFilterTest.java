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

    private Authentication run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
        filter.doFilter(request, response, mock(FilterChain.class));
        return SecurityContextHolder.getContext().getAuthentication();
    }

    @Test
    void person_roles_are_converted_to_role_authorities() throws Exception {
        UUID id = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
        request.addHeader(IdentityHeaders.USER_ID, id.toString());
        request.addHeader(IdentityHeaders.USER_ROLES, "STUDENT,PROFESSOR");
        request.addHeader(IdentityHeaders.SESSION_ID, "sid-1");

        Authentication auth = run(request, new MockHttpServletResponse());

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_STUDENT", "ROLE_PROFESSOR");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).id()).isEqualTo(id);
    }

    @Test
    void service_identity_uses_the_signed_header_and_keeps_scopes_as_authorities() throws Exception {
        UUID organizationId = UUID.randomUUID();
        MockHttpServletRequest request = tenantServiceRequest();
        request.addHeader(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());

        Authentication auth = run(request, new MockHttpServletResponse());

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_MS", "users.profile.read");
        assertThat(((GatewayPrincipal) auth.getPrincipal()).organizationId()).isEqualTo(organizationId);
    }

    @Test
    void service_query_is_only_a_comparison_with_the_signed_organization_header() throws Exception {
        UUID organizationId = UUID.randomUUID();
        MockHttpServletRequest request = tenantServiceRequest();
        request.addHeader(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        request.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, organizationId.toString());

        assertThat(((GatewayPrincipal) run(request, new MockHttpServletResponse()).getPrincipal())
                .organizationId()).isEqualTo(organizationId);
    }

    @Test
    void service_without_header_on_tenant_route_gets_organization_required_problem() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(run(tenantServiceRequest(), response)).isNull();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString()).contains("https://tpi.utn.frc/errors/organization-required");
    }

    @Test
    void different_query_gets_organization_mismatch_problem() throws Exception {
        MockHttpServletRequest request = tenantServiceRequest();
        request.addHeader(IdentityHeaders.ORGANIZATION_ID, UUID.randomUUID().toString());
        request.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(run(request, response)).isNull();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString()).contains("https://tpi.utn.frc/errors/organization-mismatch");
    }

    @Test
    void malformed_query_is_a_typed_bad_request() throws Exception {
        MockHttpServletRequest request = tenantServiceRequest();
        request.addHeader(IdentityHeaders.ORGANIZATION_ID, UUID.randomUUID().toString());
        request.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, "not-a-uuid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(run(request, response)).isNull();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentType()).startsWith("application/problem+json");
    }

    @Test
    void orgless_token_issuance_remains_reachable_without_an_organization_header() throws Exception {
        MockHttpServletRequest request = tenantServiceRequest();
        request.setRequestURI("/api/users/public/auth/token");

        Authentication auth = run(request, new MockHttpServletResponse());

        assertThat(((GatewayPrincipal) auth.getPrincipal()).organizationId()).isNull();
    }

    @Test
    void orgless_service_routes_accept_a_service_without_an_organization_header() throws Exception {
        for (String path : new String[] {"/api/users/internal/authz/permissions", "/.well-known/jwks.json",
                "/actuator/health"}) {
            MockHttpServletRequest request = tenantServiceRequest();
            request.setRequestURI(path);
            MockHttpServletResponse response = new MockHttpServletResponse();

            Authentication authentication = run(request, response);

            assertThat(response.getStatus()).as(path).isEqualTo(200);
            assertThat(((GatewayPrincipal) authentication.getPrincipal()).organizationId()).as(path).isNull();
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void person_query_cannot_select_a_different_organization() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
        request.addHeader(IdentityHeaders.USER_ID, UUID.randomUUID().toString());
        request.addHeader(IdentityHeaders.USER_ROLES, "STUDENT");
        request.addHeader(IdentityHeaders.ORGANIZATION_ID, UUID.randomUUID().toString());
        request.setParameter(GatewayIdentityFilter.ORGANIZATION_PARAM, UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(run(request, response)).isNull();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("https://tpi.utn.frc/errors/organization-mismatch");
    }

    @Test
    void missing_identity_headers_do_not_authenticate_public_requests() throws Exception {
        assertThat(run(new MockHttpServletRequest(), new MockHttpServletResponse())).isNull();
    }

    private static MockHttpServletRequest tenantServiceRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/users/profile/lookup");
        request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
        request.addHeader(IdentityHeaders.SERVICE_ID, "courses-service");
        request.addHeader(IdentityHeaders.SERVICE_SCOPES, "MS,users.profile.read");
        return request;
    }
}

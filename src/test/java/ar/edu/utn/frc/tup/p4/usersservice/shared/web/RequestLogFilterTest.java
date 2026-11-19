package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLogFilterTest {

    private static final String ORGANIZATION = "7d4f2a6e-1b3c-4e5f-8a9b-0c1d2e3f4a5b";

    private final RequestLogFilter filter = new RequestLogFilter();

    private String organizationLoggedFor(MockHttpServletRequest request) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(MDC.get("organizationId")));
        assertThat(MDC.get("organizationId")).isNull();
        return seen.get();
    }

    @Test
    void logsTheOrganizationTheGatewayResolved() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.addHeader("X-Organization-Id", ORGANIZATION);

        assertThat(organizationLoggedFor(request)).isEqualTo(ORGANIZATION);
    }

    @Test
    void logsTheOrganizationAServiceAsserts() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/mini-profiles");
        request.setParameter("organization_id", ORGANIZATION);

        assertThat(organizationLoggedFor(request)).isEqualTo(ORGANIZATION);
    }

    @Test
    void leavesOutAnOrganizationThatIsNotAUuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.addHeader("X-Organization-Id", "uba\nFAKE LINE");

        assertThat(organizationLoggedFor(request)).isNull();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.SupportAccessCookieWriter;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupportGrantControllerTest {

    @Test
    void entering_support_replaces_the_browser_session_and_clears_platform_refresh() {
        SupportGrantService grants = mock(SupportGrantService.class);
        ClientContextResolver contextResolver = mock(ClientContextResolver.class);
        SupportAccessCookieWriter cookies = new SupportAccessCookieWriter(new CookieProperties(false));
        SupportGrantController controller = new SupportGrantController(grants, cookies, contextResolver);
        UUID userId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        String priorSid = UUID.randomUUID().toString();
        GatewayPrincipal principal = new GatewayPrincipal("user", userId, null, priorSid);
        ClientContext context = new ClientContext("192.0.2.10", "browser");
        when(contextResolver.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context);
        when(grants.issueSession(userId, grantId, context, priorSid))
                .thenReturn(new SupportGrantService.IssuedSupportSession("support-token", Duration.ofMinutes(10)));
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.issueSession(principal, grantId, new MockHttpServletRequest(), response);

        verify(grants).issueSession(userId, grantId, context, priorSid);
        assertThat(response.getHeaders("Set-Cookie")).anyMatch(value -> value.contains("fu_at=support-token"));
        assertThat(response.getHeaders("Set-Cookie")).anyMatch(value -> value.contains("fu_rt=")
                && value.contains("Max-Age=0") && value.contains("Path=/api/users/"));
    }

    @Test
    void ending_support_revokes_the_current_session_and_clears_both_cookies() {
        SupportGrantService grants = mock(SupportGrantService.class);
        SupportGrantController controller = new SupportGrantController(grants,
                new SupportAccessCookieWriter(new CookieProperties(false)), mock(ClientContextResolver.class));
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.exitSupport(new GatewayPrincipal("user", userId, null, sid), response);

        verify(grants).endSupportSession(userId, sid);
        assertThat(response.getHeaders("Set-Cookie")).anyMatch(value -> value.contains("fu_at=")
                && value.contains("Max-Age=0"));
        assertThat(response.getHeaders("Set-Cookie")).anyMatch(value -> value.contains("fu_rt=")
                && value.contains("Max-Age=0") && value.contains("Path=/api/users/"));
    }
}

package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HttpPermissionSourceTest {
    final RestClient.Builder builder = RestClient.builder().baseUrl("http://users.test");
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final HttpPermissionSource source = new HttpPermissionSource(builder.build(), () -> "service-token-fixture", new AuthzProperties.Headers());

    @AfterEach void cleanup() { RequestContextHolder.resetRequestAttributes(); }

    @Test void requestsAgreedEndpointWithServiceTokenAndCorrelationOnly() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
        server.expect(requestTo("http://users.test/internal/authz/users/" + USER + "/permissions"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer service-token-fixture"))
                .andExpect(header("traceparent", PARENT))
                .andExpect(header("X-Request-Id", REQUEST_ID))
                .andExpect(headerDoesNotExist("X-User-Id"))
                .andExpect(headerDoesNotExist("Cookie"))
                .andRespond(withSuccess("{\"user_id\":\"" + USER + "\",\"organization_id\":\"" + ORG
                        + "\",\"version\":17,\"permissions\":[\"" + PERMISSION + "\"]}", MediaType.APPLICATION_JSON));
        assertThat(source.load(USER)).isEqualTo(snapshot(USER));
        server.verify();
    }
    @Test void gatewayRequestIdFormatIsPreserved() {
        var request = request();
        request.removeHeader("X-Request-Id");
        request.addHeader("X-Request-Id", "request-abc_123.v1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        server.expect(anything()).andExpect(header("X-Request-Id", "request-abc_123.v1"))
                .andRespond(withSuccess("{\"user_id\":\"" + USER + "\",\"version\":1,\"permissions\":[]}", MediaType.APPLICATION_JSON));
        source.load(USER);
        server.verify();
    }

    @Test void upstreamErrorsDoNotExposeBodyOrExceptionCause() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("private upstream details"));
        var thrown = catchThrowable(() -> source.load(USER));
        assertThat(thrown).isInstanceOf(UsersUnavailableException.class).hasNoCause();
        assertThat(thrown.getMessage()).doesNotContain("private");
    }
    @Test void definitiveClientErrorsRejectInsteadOfUsingStalePermissions() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.NOT_FOUND).body("private upstream details"));
        assertThatThrownBy(() -> source.load(USER)).isInstanceOf(PermissionSourceRejectedException.class).hasNoCause();
    }
    @Test void wrongUserResponseIsRejected() {
        server.expect(anything()).andRespond(withSuccess("{\"user_id\":\"" + OTHER_USER
                + "\",\"version\":1,\"permissions\":[]}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> source.load(USER)).isInstanceOf(UsersUnavailableException.class);
    }
    @Test void platformResponseAllowsNullOrganization() {
        server.expect(anything()).andRespond(withSuccess("{\"user_id\":\"" + USER
                + "\",\"organization_id\":null,\"version\":1,\"permissions\":[\"platform.organization.write\"]}", MediaType.APPLICATION_JSON));
        assertThat(source.load(USER).organizationId()).isNull();
    }
}

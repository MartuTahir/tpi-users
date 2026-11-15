package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UsersAuthzErrorResponderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T15:04:05.678Z"), ZoneOffset.UTC);

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(CLOCK);
    private final UsersAuthzErrorResponder responder = new UsersAuthzErrorResponder(handler);
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/profile/x/mini");

    @BeforeEach
    void bindRequest() {
        request.addHeader("X-Request-Id", "req-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void releaseRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void a_starter_denial_carries_the_whole_error_contract() {
        ResponseEntity<?> response = responder.denied();

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED);
        assertThat(body.getInstance()).hasToString("/api/users/profile/x/mini");
        assertThat(body.getProperties())
                .containsEntry("code", "FORBIDDEN")
                .containsEntry("params", Map.of())
                .containsEntry("errors", List.of())
                .containsEntry("timestamp", "2026-10-12T15:04:05Z")
                .containsEntry("request_id", "req-1");
    }

    @Test
    void a_starter_denial_is_the_body_a_controller_raises_for_the_same_request() {
        assertThat(responder.denied().getBody())
                .isEqualTo(handler.api(ApiException.accessDenied(), request).getBody());
    }

    @Test
    void a_starter_not_found_is_the_body_of_a_missing_row() {
        ResponseEntity<?> response = responder.notFound();

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body.getType()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND);
        assertThat(body.getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
        assertThat(body).isEqualTo(handler.api(ApiException.routeNotFound(), request).getBody());
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A platform user (no organization of their own) acting inside an organization is in a support
 * session, which must stay read-only except for the exit call.
 */
class SupportReadOnlyInterceptorTest {

    private static final String EXIT = "/platform/support-grants/session/exit";

    private final UserRepository users = mock(UserRepository.class);
    private final SupportReadOnlyInterceptor interceptor = new SupportReadOnlyInterceptor(users);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(Object principal) {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private void platformActorInSupportSession() {
        UUID id = UUID.randomUUID();
        User platformUser = User.create("Sup", "Port", "support@example.com", "hash", Role.ADMIN, "v1");
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(platformUser));
        authenticate(new GatewayPrincipal("user", id, null, "sid", UUID.randomUUID()));
    }

    private boolean handle(String method, String uri) {
        return interceptor.preHandle(new MockHttpServletRequest(method, uri), response, new Object());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS", "get"})
    void read_only_methods_pass_during_a_support_session(String method) {
        platformActorInSupportSession();
        assertThat(handle(method, "/users")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void write_methods_are_denied_during_a_support_session(String method) {
        platformActorInSupportSession();
        assertThatThrownBy(() -> handle(method, "/users/1")).isInstanceOf(ApiException.class);
    }

    @Test
    void the_exit_route_is_the_only_write_allowed() {
        platformActorInSupportSession();
        assertThat(handle("POST", "/api/v1" + EXIT)).isTrue();
    }

    @Test
    void the_exit_route_does_not_open_other_methods() {
        platformActorInSupportSession();
        assertThatThrownBy(() -> handle("DELETE", EXIT)).isInstanceOf(ApiException.class);
    }

    @Test
    void anonymous_requests_are_not_blocked() {
        assertThat(handle("POST", "/users")).isTrue();
        verifyNoInteractions(users);
    }

    @Test
    void a_non_gateway_principal_is_not_blocked() {
        authenticate("plain-string-principal");
        assertThat(handle("POST", "/users")).isTrue();
        verifyNoInteractions(users);
    }

    @Test
    void service_principals_are_not_blocked() {
        authenticate(new GatewayPrincipal("service", UUID.randomUUID(), "svc", null, UUID.randomUUID()));
        assertThat(handle("POST", "/users")).isTrue();
        verifyNoInteractions(users);
    }

    @Test
    void a_person_without_organization_context_is_not_in_a_support_session() {
        authenticate(new GatewayPrincipal("user", UUID.randomUUID(), null, "sid", null));
        assertThat(handle("POST", "/users")).isTrue();
        verifyNoInteractions(users);
    }

    @Test
    void an_unknown_or_deleted_actor_is_not_blocked_here() {
        UUID id = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.empty());
        authenticate(new GatewayPrincipal("user", id, null, "sid", UUID.randomUUID()));
        assertThat(handle("POST", "/users")).isTrue();
    }

    @Test
    void a_member_of_an_organization_may_write_inside_it() {
        UUID organizationId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        User member = User.createForOrganization(organizationId, "Org", "Member", "m@example.com", "hash",
                Role.ADMIN, "v1");
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(member));
        authenticate(new GatewayPrincipal("user", id, null, "sid", organizationId));
        assertThat(handle("POST", "/users")).isTrue();
    }
}

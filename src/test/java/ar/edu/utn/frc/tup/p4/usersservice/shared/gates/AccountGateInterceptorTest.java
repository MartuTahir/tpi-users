package ar.edu.utn.frc.tup.p4.usersservice.shared.gates;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountGateInterceptorTest {

    private static final Instant NOW = Instant.parse("2026-04-01T00:00:00Z");

    UserRepository repo = mock(UserRepository.class);
    TermsVersionRepository termsVersions = mock(TermsVersionRepository.class);
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    AccountGateInterceptor interceptor = new AccountGateInterceptor(repo, termsVersions, clock);
    UUID userId = UUID.randomUUID();

    static class Handlers {
        public void protectedEndpoint() { }
        @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                          SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
        public void me() { }
        /** The same exemptions as POST /api/users/auth/password/change. */
        @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
        public void passwordChange() { }
        /** The same exemptions as PATCH /api/users/me/onboarding. */
        @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.PASSWORD})
        public void onboarding() { }
        /** The same exemptions as the TERMS-gate exit endpoints (B5). */
        @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                          SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
        public void acceptTerms() { }
    }

    private HandlerMethod handler(String methodName) throws Exception {
        Method m = Handlers.class.getMethod(methodName);
        return new HandlerMethod(new Handlers(), m);
    }

    private void authenticatePerson() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        new GatewayPrincipal("user", userId, null), null, List.of()));
    }

    private User user(AccountStatus status, boolean mustChangePassword, boolean firstLogin) {
        return user(status, mustChangePassword, firstLogin, "v1");
    }

    private User user(AccountStatus status, boolean mustChangePassword, boolean firstLogin, String acceptedTermsVersion) {
        User u = User.create("Ana", "P", "a@utn.edu.ar", "$2a$12$h", Role.STUDENT, acceptedTermsVersion);
        u.forceStatusForTest(status);
        if (mustChangePassword) u.requirePasswordChange();
        if (!firstLogin) {
            u.completeOnboarding(true);
            u.clearFirstLogin();
        }
        return u;
    }

    private TermsVersion activeVersion(String versionCode, Instant enforcementDate) {
        TermsVersion v = TermsVersion.draft(versionCode);
        v.schedule(NOW.minus(Duration.ofDays(30)), NOW.minus(Duration.ofDays(30)), enforcementDate);
        v.activate();
        return v;
    }

    @BeforeEach
    void setUp() { authenticatePerson(); }

    @AfterEach
    void cleanUp() { SecurityContextHolder.clearContext(); }

    @Test
    void a_pending_account_blocks_a_protected_endpoint() throws Exception {
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.PENDING_COURSE, false, false)));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getExtras())
                        .containsEntry("account_status", "PENDING_COURSE"));
    }

    @Test
    void a_suspended_account_gets_its_own_type_and_not_pending_account() throws Exception {
        // The frontend opens the pending screen on pending-account; a suspension
        // has to end the session instead, so it cannot share that type.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.SUSPENDED, false, false)));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                });
    }

    @Test
    void GET_me_passes_through_all_four_gates() throws Exception {
        // This is how the frontend finds out WHAT the account is missing
        // for the person. If it were also blocked, there would be no way to know.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.PENDING_COURSE, true, true, null)));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("me"))).isTrue();
    }

    @Test
    void pending_onboarding_blocks_even_when_the_account_is_ACTIVE() throws Exception {
        // DoD criterion #7.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, true)));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("onboarding");
    }

    @Test
    void both_exit_endpoints_work_with_both_gates_pending() throws Exception {
        // RF-USR-01. The initial ADMIN starts with mustChangePassword AND firstLogin
        // set to true. If each endpoint exempted only ONE gate, onboarding would
        // block the password endpoint and password would block onboarding, leaving
        // the account locked and the requirement impossible to satisfy.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, true, true)));

        assertThat(interceptor.preHandle(new MockHttpServletRequest(),
                new MockHttpServletResponse(), handler("passwordChange"))).isTrue();
        assertThat(interceptor.preHandle(new MockHttpServletRequest(),
                new MockHttpServletResponse(), handler("onboarding"))).isTrue();
    }

    @Test
    void both_exit_endpoints_still_respect_the_account_status_gate() throws Exception {
        // What is NOT relaxed: an account that is not ACTIVE completes no
        // onboarding and changes no password. They only unblock each other.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.PENDING_COURSE, true, true)));

        assertThatThrownBy(() -> interceptor.preHandle(new MockHttpServletRequest(),
                new MockHttpServletResponse(), handler("onboarding")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
                    assertThat(api.getExtras()).containsEntry("account_status", "PENDING_COURSE");
                });
    }

    @Test
    void a_service_token_does_not_pass_through_any_gate() throws Exception {
        // An MS does not stand for a person with an account: no status to check.
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        new GatewayPrincipal("service", null, "courses-service"), null, List.of()));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint"))).isTrue();
    }

    @Test
    void gate_order_is_account_status_password_onboarding() throws Exception {
        // With all three active, STATUS wins: it is the most restrictive and the
        // one the frontend has to resolve first.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.PENDING_EMAIL, true, true)));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
                    assertThat(api.getExtras()).containsEntry("account_status", "PENDING_EMAIL");
                });
    }

    @Test
    void terms_gate_blocks_an_account_that_never_accepted_anything() throws Exception {
        // DEC-T01 - scenario 2a: always blocking, no grace period.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, false, null)));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.TERMS_PENDING));
    }

    @Test
    void terms_gate_does_not_block_a_newer_version_without_an_enforcement_date() throws Exception {
        // DEC-T01 - scenario 4a: no enforcementDate means it never blocks.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, false, "v1")));
        when(termsVersions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeVersion("v2", null)));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint"))).isTrue();
    }

    @Test
    void terms_gate_does_not_block_while_the_enforcement_date_is_still_in_the_future() throws Exception {
        // DEC-T01 - scenario 5a: grace period in progress.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, false, "v1")));
        when(termsVersions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeVersion("v2", NOW.plus(Duration.ofDays(1)))));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint"))).isTrue();
    }

    @Test
    void terms_gate_blocks_once_the_enforcement_date_is_reached_without_reaccepting() throws Exception {
        // DEC-T01 - scenario 5b/6: the grace period ended.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, false, "v1")));
        when(termsVersions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeVersion("v2", NOW.minus(Duration.ofSeconds(1)))));

        assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.TERMS_PENDING));
    }

    @Test
    void terms_gate_does_not_block_a_user_who_already_accepted_the_active_version() throws Exception {
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, false, false, "v2")));
        when(termsVersions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeVersion("v2", NOW.minus(Duration.ofSeconds(1)))));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("protectedEndpoint"))).isTrue();
    }

    @Test
    void terms_gate_simultaneous_with_onboarding_is_still_resolvable_via_its_own_exit_point() throws Exception {
        // Both gates pending at once (e.g. a bootstrapped admin, DEC-T08): the
        // TERMS exit endpoint must not itself be blocked by the sibling gate.
        when(repo.findByIdAndDeletedAtIsNull(any()))
                .thenReturn(Optional.of(user(AccountStatus.ACTIVE, true, true, null)));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest(), new MockHttpServletResponse(), handler("acceptTerms"))).isTrue();
    }
}

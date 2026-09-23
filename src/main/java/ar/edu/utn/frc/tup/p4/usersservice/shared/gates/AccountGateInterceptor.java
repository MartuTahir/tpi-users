package ar.edu.utn.frc.tup.p4.usersservice.shared.gates;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.EnumSet;
import java.util.Set;

import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.ACCOUNT_STATUS;
import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.ONBOARDING;
import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.PASSWORD;

/**
 * DEC-14 - the three gates of section 8, in order, each with its own error type.
 * They only apply to X-Principal-Type: user.
 *
 * DEC-23: these are the FINE gates, over users-service routes. The coarse gate
 * over other services' routes is applied by the gateway, reading the est/pwd/onb
 * claims - this service never sees that traffic.
 */
@Component
public class AccountGateInterceptor implements HandlerInterceptor {

    /** Repository used to read the account state of the caller. */
    private final UserRepository repo;

    /**
     * Creates the interceptor with the user repository.
     *
     * @param userRepository the repository of platform users
     */
    public AccountGateInterceptor(UserRepository userRepository) {
        this.repo = userRepository;
    }

    /**
     * Applies the three fine gates to person requests on users-service routes.
     *
     * @param req the incoming request
     * @param res the response being written
     * @param handler the handler chosen for the request
     * @return {@code true} always: the gates reject by throwing, never by veto
     */
    @Override
    public boolean preHandle(@NonNull HttpServletRequest req, @NonNull HttpServletResponse res,
                             @NonNull Object handler) {
        if (!(handler instanceof HandlerMethod hm)) {
            return true;
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof GatewayPrincipal p) || !p.isPerson()) {
            return true;   // Public route or service token: no gate applies.
        }

        Set<SkipAccountGate.Gate> exemptions = exemptionsFor(hm);
        if (exemptions.containsAll(EnumSet.allOf(SkipAccountGate.Gate.class))) {
            return true;
        }

        // One query per authenticated person request. The status does NOT come
        // the headers: the source of truth is the row, not the token (DEC-23).
        User u = repo.findByIdAndDeletedAtIsNull(p.id())
                .orElseThrow(ApiException::invalidCredentials);

        if (!exemptions.contains(ACCOUNT_STATUS) && u.getAccountStatus() != AccountStatus.ACTIVE) {
            throw ApiException.pendingAccount(u.getAccountStatus());
        }
        if (!exemptions.contains(PASSWORD) && u.mustChangePassword()) {
            throw ApiException.passwordChangeRequired();
        }
        if (!exemptions.contains(ONBOARDING) && u.isFirstLogin()) {
            throw ApiException.onboardingPending();
        }
        return true;
    }

    private Set<SkipAccountGate.Gate> exemptionsFor(HandlerMethod hm) {
        SkipAccountGate a = hm.getMethodAnnotation(SkipAccountGate.class);
        return a == null ? EnumSet.noneOf(SkipAccountGate.Gate.class)
                         : EnumSet.copyOf(java.util.List.of(a.value()));
    }
}

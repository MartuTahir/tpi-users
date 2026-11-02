package ar.edu.utn.frc.tup.p4.usersservice.shared.gates;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.ACCOUNT_STATUS;
import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.ONBOARDING;
import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.PASSWORD;
import static ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate.Gate.TERMS;

/**
 * DEC-14/DEC-T04 - the four gates of section 8, in order, each with its own
 * error type. They only apply to X-Principal-Type: user.
 *
 * DEC-23: these are the FINE gates, over users-service routes. The coarse gate
 * over other services' routes is applied by the gateway, reading the est/pwd/onb
 * claims - this service never sees that traffic.
 */
@Component
public class AccountGateInterceptor implements HandlerInterceptor {

    /** Repository used to read the account state of the caller. */
    private final UserRepository repo;

    /** Repository used to read the active terms version (DEC-T01). */
    private final TermsVersionRepository termsVersions;

    /** Clock the TERMS gate compares {@code enforcementDate} against. */
    private final Clock clock;

    /**
     * Creates the interceptor with the user repository.
     *
     * @param userRepository the repository of platform users
     * @param termsVersionRepository the repository of terms versions
     * @param systemClock clock the TERMS gate compares {@code enforcementDate} against
     */
    public AccountGateInterceptor(UserRepository userRepository, TermsVersionRepository termsVersionRepository,
                                  Clock systemClock) {
        this.repo = userRepository;
        this.termsVersions = termsVersionRepository;
        this.clock = systemClock;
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
            // A suspension is not a pending validation: its own type lets the
            // frontend end the session instead of opening the pending screen.
            throw u.getAccountStatus() == AccountStatus.SUSPENDED
                    ? ApiException.accountSuspended()
                    : ApiException.pendingAccount(u.getAccountStatus());
        }
        if (!exemptions.contains(PASSWORD) && u.mustChangePassword()) {
            throw ApiException.passwordChangeRequired();
        }
        if (!exemptions.contains(ONBOARDING) && u.isFirstLogin()) {
            throw ApiException.onboardingPending();
        }
        if (!exemptions.contains(TERMS) && isTermsPending(u)) {
            throw ApiException.termsPending();
        }
        return true;
    }

    /**
     * DEC-T01: pending if never accepted, or if the ACTIVE version's
     * {@code enforcementDate} passed without accepting that exact version.
     * No {@code enforcementDate} means an indefinite grace period.
     *
     * @param u the caller's account row
     * @return {@code true} when the TERMS gate blocks this request
     */
    private boolean isTermsPending(User u) {
        if (u.getAcceptedTermsVersion() == null) {
            return true;
        }
        // One extra query per authenticated request (DEC-T20): the ACTIVE row
        // changes rarely, so a short-TTL cache invalidated on activation would
        // remove it, but that is deferred - see docs/SPEC-terms-of-service.md.
        Optional<TermsVersion> active = termsVersions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE);
        if (active.isEmpty()) {
            return false;
        }
        TermsVersion v = active.get();
        return v.getEnforcementDate() != null
                && !v.getEnforcementDate().isAfter(clock.instant())
                && !v.getVersionCode().equals(u.getAcceptedTermsVersion());
    }

    private Set<SkipAccountGate.Gate> exemptionsFor(HandlerMethod hm) {
        SkipAccountGate a = hm.getMethodAnnotation(SkipAccountGate.class);
        return a == null ? EnumSet.noneOf(SkipAccountGate.Gate.class)
                         : EnumSet.copyOf(java.util.List.of(a.value()));
    }
}

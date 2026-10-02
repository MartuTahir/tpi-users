package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Taiga #2189 / US #214: which account states may complete a login, and which
 * may walk away holding tokens.
 *
 * <p>The gap this suite pins is in the token ISSUER, not in the gates that run
 * afterwards. {@code AccountGateInterceptor} and the Gateway's
 * {@code AccountStateGuard} already block what a non-ACTIVE token can reach, so
 * a PENDING_EMAIL account looks harmless in the existing tests: it logs in, gets
 * a token, and only trips over it somewhere downstream. Nothing stopped the
 * emission itself.
 *
 * <p>The three states do NOT share one expected answer, which is why they are
 * not a parameterized test:
 *
 * <ul>
 *   <li><b>PENDING_EMAIL</b> is the real gap. The account has a password, so
 *       {@code verifyCredentials} succeeds, the code is rendered and the pair is
 *       minted with {@code est=PENDING_EMAIL}. This suite must go from one red
 *       test to green.</li>
 *   <li><b>DEACTIVATED</b> is already refused today, because
 *       {@code deactivate()} also sets {@code deleted_at} and the row stops
 *       being findable. Criterion #1 holds; what matters is freezing HOW, so the
 *       two green tests below protect properties an over-eager fix would break.</li>
 *   <li><b>PENDING_COURSE</b> must keep completing the login: RF-USR-05f
 *       restricts ACCESS TO FEATURES, not token issuance, and the token is how
 *       the person reaches {@code GET /me} to find out what is missing. It is
 *       covered by {@code LoginIT#pendingCourseAccountCanLogInAndItsTokenReflectsTheStatus},
 *       not repeated here.</li>
 * </ul>
 *
 * <p>No {@code @Import(TestOtpSpy.Config.class)}: a refused login must never
 * reach the point of sending a code, so there is no code to read.
 */
class AccountStateLoginIT extends AbstractIntegrationTest {

    /** Matches a real password so no failure can be blamed on the credential. */
    private static final String PASSWORD = "validpassword1";

    /** Wrong on purpose: used where the password must NOT be the deciding factor. */
    private static final String WRONG_PASSWORD = "wrongpassword9";

    /**
     * One MySQL is shared by every IT with no cleanup between them, so a fixed
     * address is a duplicate-key collision waiting to happen.
     */
    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";

    @Autowired AuthService auth;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;
    @Autowired TokenStore store;
    @Autowired OutboxRepository outbox;

    /**
     * Builds the account through the real transitions instead of
     * {@code forceStatusForTest}: the state has to be reachable in production for
     * the test to mean anything.
     *
     * @param status the state the fixture must end up in
     * @param email  the address to register
     * @return the persisted user
     */
    private User userIn(AccountStatus status, String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode(PASSWORD),
                Role.STUDENT, "v1");
        if (status == AccountStatus.PENDING_COURSE) {
            user.activate();
        } else if (status == AccountStatus.DEACTIVATED) {
            user.deactivate();
        }
        // A fixture in the wrong state would make a test pass for the wrong
        // reason, or fail while looking like a bug in the code under test.
        assertThat(user.getAccountStatus()).isEqualTo(status);
        return repo.saveAndFlush(user);
    }

    @Test
    void aPendingEmailAccountIsRefusedWithItsState() {
        User user = userIn(AccountStatus.PENDING_EMAIL, "pendmail" + SUF);

        assertThatThrownBy(() -> auth.login(user.getEmail(), PASSWORD))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException error = (ApiException) e;
                    // 403 and not 401: a 401 tells the frontend to send the
                    // person back to the login screen, which is exactly where
                    // they already are, and the password they typed was right.
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    // The state travels in the body so the frontend can say WHICH
                    // thing is missing, without a second round trip.
                    assertThat(error.getExtras()).containsEntry("accountStatus", "PENDING_EMAIL");
                });

        // "No tokens" is not merely "login threw": nothing may be left behind
        // that could still be turned into a token later.
        assertThat(store.findSessionId(user.getId())).isEmpty();
        assertThat(outbox.findAll())
                .filteredOn(event -> event.getPayload().contains("EMAIL_2FA"))
                .noneMatch(event -> event.getPayload().contains(user.getEmail()));
    }

    @Test
    void aDeactivatedAccountStaysInvisibleRatherThanMerelyRefused() {
        // Criterion #1 already holds, and HOW it holds is what is worth freezing.
        // deactivate() sets deleted_at, the row stops being findable, and the
        // login answers invalidCredentials: the same 401 an address nobody
        // registered gets. Reporting a 403 that names DEACTIVATED would satisfy
        // the criterion and break the guarantee at the same time -- it would turn
        // "this account is blocked" into a working oracle for who has an account.
        userIn(AccountStatus.DEACTIVATED, "deact" + SUF);

        ApiException onDeactivated = capture(() -> auth.login("deact" + SUF, PASSWORD));
        ApiException onUnknownEmail = capture(() -> auth.login("nobody" + SUF, PASSWORD));

        // Pinned explicitly and not only by comparison, so the report of a
        // failure states WHICH contract broke instead of just "these two differ".
        assertThat(onDeactivated.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(onDeactivated.getType()).isEqualTo(ErrorTypes.INVALID_CREDENTIALS);
        // No accountStatus extra: naming DEACTIVATED here is the oracle.
        assertThat(onDeactivated.getExtras()).doesNotContainKey("accountStatus");

        assertThat(onDeactivated.getStatus()).isEqualTo(onUnknownEmail.getStatus());
        assertThat(onDeactivated.getType()).isEqualTo(onUnknownEmail.getType());
        assertThat(onDeactivated.getMessage()).isEqualTo(onUnknownEmail.getMessage());
    }

    @Test
    void aWrongPasswordIsRefusedBeforeTheAccountStateIsEvenLookedAt() {
        // Non-negotiable 5 of this service: nothing about a login attempt may
        // tell "this account is blocked" apart from "this address is not
        // registered". The PENDING_EMAIL check therefore has to run AFTER the
        // password. Run it first and the two answers below diverge, and that
        // divergence is an oracle for enumerating registered addresses.
        userIn(AccountStatus.PENDING_EMAIL, "enum" + SUF);

        ApiException onPendingAccount = capture(() -> auth.login("enum" + SUF, WRONG_PASSWORD));
        ApiException onUnknownEmail = capture(() -> auth.login("nobody" + SUF, WRONG_PASSWORD));

        assertThat(onPendingAccount.getStatus()).isEqualTo(onUnknownEmail.getStatus());
        assertThat(onPendingAccount.getType()).isEqualTo(onUnknownEmail.getType());
        assertThat(onPendingAccount.getMessage()).isEqualTo(onUnknownEmail.getMessage());
    }

    /**
     * @param action the call expected to be refused
     * @return the {@link ApiException} it refused with
     */
    private ApiException capture(Runnable action) {
        try {
            action.run();
        } catch (ApiException exception) {
            return exception;
        }
        throw new AssertionError("The login was expected to be refused and it was not");
    }
}
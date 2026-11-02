package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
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
 * <p>{@code TestOtpSpy} is imported for the second-factor case, where a code IS
 * legitimately rendered before the account turns out to be refused. The refused
 * logins assert on the absence of a session and of an EMAIL_2FA outbox event
 * instead of on a captured code, so the spy costs them nothing.
 */
@Import(TestOtpSpy.Config.class)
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
    @Autowired TestOtpSpy otpSpy;
    @Autowired UserProfileDetailsRepository profileDetails;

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
                    assertThat(error.getExtras()).containsEntry("account_status", "PENDING_EMAIL");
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
        // No account_status extra: naming DEACTIVATED here is the oracle.
        assertThat(onDeactivated.getExtras()).doesNotContainKey("account_status");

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

    @Test
    void aRefreshCannotKeepMintingTokensForAnAccountLeftPendingEmail() {
        // The window this closes. PENDING_EMAIL is only ever the state a fresh
        // registration starts in -- VALID_TRANSITIONS has no edge back into it --
        // so the only way to hold a refresh token while sitting in it is to have
        // logged in before the issuer was guarded. Before the fix that token kept
        // working for its full seven days, and every refresh pushed the deadline
        // out again. The fixture reproduces exactly that ordering: tokens minted
        // while the account was reachable, the account PENDING_EMAIL afterwards.
        User user = userIn(AccountStatus.PENDING_COURSE, "refresh" + SUF);
        var tokens = auth.issueTokenPair(user.getId());

        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        repo.saveAndFlush(user);

        assertThatThrownBy(() -> auth.refresh(tokens.refreshToken()))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException error = (ApiException) e;
                    // 403, same type the login answers: this account still exists
                    // and still has valid credentials, it is simply not enabled.
                    // A 401 would send the frontend back to a login that fails the
                    // same way, and the session error types mean "somebody else
                    // logged in", which nobody did.
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(error.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
                    assertThat(error.getExtras()).containsEntry("account_status", "PENDING_EMAIL");
                });
    }

    @Test
    void aSecondFactorVerifyCannotMintTokensForAnAccountLeftPendingEmail() {
        // The same window, five minutes wide instead of seven days: the challenge
        // TTL. What it pins is WHERE the check sits. Move it out of the issuer and
        // back down into refresh() alone and this test goes red, which is the only
        // thing that stops that refactor from looking harmless.
        User user = userIn(AccountStatus.PENDING_COURSE, "twofa" + SUF);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        repo.saveAndFlush(user);

        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode()))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException error = (ApiException) e;
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(error.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
                    assertThat(error.getExtras()).containsEntry("account_status", "PENDING_EMAIL");
                });
    }

    @Test
    void anIssueTokenPairForPendingEmailLeavesNoSession() {
        // `issueTokenPair` is the Redis-side writer of the per-session record
        // and the chokepoint for the post-2FA login (HU #4075). A guard
        // that fires AFTER saveSession answers 403 on the wire and still leaves
        // the user with a session pointing at a sid that never received a token.
        // A later refresh then sees that sid is no longer the current one and
        // answers session-closed, which is a denial-of-service for the user.
        //
        // The first three lines pin the contract; the LAST one pins the order.
        // Run the test against the buggy code and that last assertion is what
        // goes red, which is the only signal that says "the guard is at the
        // wrong end".
        User user = userIn(AccountStatus.PENDING_EMAIL, "issue" + SUF);

        assertThatThrownBy(() -> auth.issueTokenPair(user.getId()))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException error = (ApiException) e;
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(error.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
                    assertThat(error.getExtras()).containsEntry("account_status", "PENDING_EMAIL");
                });

        // The order assertion: no session was written. A guard that throws
        // AFTER saveSession has already populated a per-session key is
        // correct on the wire (it answers 403) and wrong in practice: the
        // account now has a Redis row that nothing the auth service exposes
        // can ever resolve into a token.
        assertThat(store.findSessionId(user.getId())).isEmpty();
    }

    @Test
    void aRefreshForPendingEmailLeavesTheRefreshTokenAlive() {
        // One step deeper than the login case. rotateRefresh reads the
        // presented token, deletes it and leaves the "already rotated"
        // marker in ONE Lua call (RedisTokenStore), so the moment refresh()
        // hits that line the token is gone from Redis. If the issuer guard
        // then throws 403, the honest client retries the refresh; the retry
        // sees the rotated marker; the store takes that as a theft signal
        // and revokes the whole family. A 403 becomes a self-DoS of a
        // legitimate session, in a flow where nobody mistyped a password
        // and nobody is replaying a stolen token.
        //
        // The test goes red on the buggy code at the SECOND refresh: the
        // token was consumed, so the second call lands on the rotated
        // marker, and the resulting error type is SESSION_CLOSED, not
        // PENDING_ACCOUNT. After the fix the second call hits the guard
        // again and answers PENDING_ACCOUNT, which proves neither the
        // token nor the family were touched.
        User user = userIn(AccountStatus.PENDING_COURSE, "refreshkeep" + SUF);
        var tokens = auth.issueTokenPair(user.getId());

        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        repo.saveAndFlush(user);

        ApiException first = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(first.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(first.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);

        // The order assertion: the same token, presented again, answers the
        // SAME way. If rotateRefresh had run, the second call would see the
        // rotated marker, take it as a replay and answer SESSION_CLOSED.
        ApiException second = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(second.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
        // A retry within the reuse grace would answer the same way, so the
        // token itself must still be there, unconsumed.
        assertThat(store.refresh(refreshJti(tokens.refreshToken()))).isPresent();
    }

    @Test
    void aRefreshForARevokedFamilyOnPendingEmailAnswersSessionClosedNotPending() {
        // A token whose family is revoked belongs to a theft signal: whoever
        // holds it must get sessionClosed. If the PENDING_EMAIL precheck ran
        // BEFORE the family check, this same call would answer 403 naming
        // PENDING_EMAIL -- an oracle telling a stale or stolen token holder
        // that the account exists and is pending. The family check has to win.
        User user = userIn(AccountStatus.PENDING_COURSE, "famrev" + SUF);
        var tokens = auth.issueTokenPair(user.getId());
        String familyId = store.refresh(refreshJti(tokens.refreshToken())).orElseThrow().familyId();
        store.revokeFamily(familyId);

        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        repo.saveAndFlush(user);

        ApiException error = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(error.getType()).isEqualTo(ErrorTypes.SESSION_CLOSED);
        // No account_status extra: naming PENDING_EMAIL here is the oracle.
        assertThat(error.getExtras()).doesNotContainKey("account_status");

        // The token was not consumed and the family stays revoked: a second
        // presentation answers the SAME sessionClosed, not a rotated-marker
        // replay signal.
        ApiException again = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(again.getType()).isEqualTo(ErrorTypes.SESSION_CLOSED);
    }

    @Test
    void aRefreshForDeactivatedUserThrowsInvalidCredentialsAndLeavesTokenAlive() {
        // tokenData() reads through findByIdAndDeletedAtIsNull and deactivate()
        // sets deleted_at, so a soft-deleted account cannot be looked up and
        // the refresh answers the same 401 an unknown account gets -- no oracle.
        // The token and its family stay alive in Redis: nothing in refresh()
        // consumed them, because tokenData() threw before rotateRefresh ran.
        User user = userIn(AccountStatus.PENDING_COURSE, "deactrefresh" + SUF);
        var tokens = auth.issueTokenPair(user.getId());

        user.deactivate();
        repo.saveAndFlush(user);

        ApiException first = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(first.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(first.getType()).isEqualTo(ErrorTypes.INVALID_CREDENTIALS);
        assertThat(first.getExtras()).doesNotContainKey("account_status");

        // The order assertion: the same token, presented again, throws the
        // SAME way. If rotateRefresh had run, the second call would land on
        // the rotated marker and answer SESSION_CLOSED instead.
        ApiException second = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(second.getType()).isEqualTo(ErrorTypes.INVALID_CREDENTIALS);
        // A retry within the reuse grace would answer the same way, so the
        // token itself must still be there, unconsumed.
        assertThat(store.refresh(refreshJti(tokens.refreshToken()))).isPresent();
    }

    @Test
    void aSuspendedAccountIsRefusedBeforeTheSecondFactor() {
        // A suspension blocks at the password step: no challenge, no code sent,
        // and its own type so the login screen does not open the pending screen.
        User user = userIn(AccountStatus.PENDING_COURSE, "susp" + SUF);
        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        ApiException error = capture(() -> auth.login(user.getEmail(), PASSWORD));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(error.getType()).isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);

        assertThat(store.findSessionId(user.getId())).isEmpty();
        assertThat(outbox.findAll())
                .filteredOn(event -> event.getPayload().contains("EMAIL_2FA"))
                .noneMatch(event -> event.getPayload().contains(user.getEmail()));
    }

    @Test
    void aWrongPasswordOnASuspendedAccountLooksLikeAnUnknownAddress() {
        User user = userIn(AccountStatus.PENDING_COURSE, "suspenum" + SUF);
        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        ApiException onSuspended = capture(() -> auth.login(user.getEmail(), WRONG_PASSWORD));
        ApiException onUnknownEmail = capture(() -> auth.login("nobody" + SUF, WRONG_PASSWORD));

        assertThat(onSuspended.getStatus()).isEqualTo(onUnknownEmail.getStatus());
        assertThat(onSuspended.getType()).isEqualTo(onUnknownEmail.getType());
        assertThat(onSuspended.getMessage()).isEqualTo(onUnknownEmail.getMessage());
    }

    @Test
    void aSecondFactorVerifyCannotMintTokensOnceTheAccountIsSuspended() {
        User user = userIn(AccountStatus.PENDING_COURSE, "susp2fa" + SUF);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        ApiException error = capture(() -> auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode()));
        assertThat(error.getType()).isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
    }

    @Test
    void retriesWithTheRightPasswordNeverTurnASuspensionIntoALock() {
        // The right password clears the failure budget before the state is refused, so a
        // suspended person retrying never reaches too-many-attempts, and nothing is left
        // to block the account once it is reactivated.
        User user = userIn(AccountStatus.PENDING_COURSE, "susplock" + SUF);
        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        for (int attempt = 0; attempt <= 5; attempt++) {
            assertThat(capture(() -> auth.login(user.getEmail(), PASSWORD)).getType())
                    .isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
        }

        User suspended = repo.findById(user.getId()).orElseThrow();
        suspended.reactivate();
        repo.saveAndFlush(suspended);
        assertThat(auth.login(user.getEmail(), PASSWORD).challengeId()).isNotNull();
    }

    @Test
    void aRefreshRacingTheSuspensionIsRefusedAndLeavesTheTokenAlive() {
        // A suspension deletes the sessions, so the usual answer is session-closed. This pins
        // the race where the session is still there: the type is the suspension and the
        // refresh token is not consumed.
        User user = userIn(AccountStatus.PENDING_COURSE, "susprefresh" + SUF);
        var tokens = auth.issueTokenPair(user.getId());

        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        ApiException error = capture(() -> auth.refresh(tokens.refreshToken()));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(error.getType()).isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
        assertThat(store.refresh(refreshJti(tokens.refreshToken()))).isPresent();
    }

    @Test
    void anOpenChallengeSendsNoAlternateCodeOnceTheAccountIsSuspended() {
        User user = userIn(AccountStatus.PENDING_COURSE, "suspalt" + SUF);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);
        long codesBefore = outbox.findAll().stream()
                .filter(event -> event.getPayload().contains("EMAIL_2FA"))
                .filter(event -> event.getPayload().contains(user.getEmail()))
                .count();

        ApiException error = capture(() -> auth.sendAlternateCode(challenge.challengeId(),
                DeliveryChannel.INSTITUTIONAL));
        assertThat(error.getType()).isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
        assertThat(outbox.findAll().stream()
                .filter(event -> event.getPayload().contains("EMAIL_2FA"))
                .filter(event -> event.getPayload().contains(user.getEmail()))
                .count()).isEqualTo(codesBefore);
    }

    @Test
    void anOpenChallengeOfADeletedAccountAnswersLikeAnUnknownChallenge() {
        // The suspension check must not change what a deleted account gets here:
        // invalid-code, the same 400 as an unknown challenge, never a 401.
        User user = userIn(AccountStatus.PENDING_COURSE, "deletedalt" + SUF);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        User deleted = repo.findById(user.getId()).orElseThrow();
        deleted.deactivate();
        repo.saveAndFlush(deleted);

        ApiException error = capture(() -> auth.sendAlternateCode(challenge.challengeId(),
                DeliveryChannel.INSTITUTIONAL));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getType()).isEqualTo(ErrorTypes.INVALID_CODE);
    }

    @Test
    void aSuspensionBetweenPasswordAndCodeRecordsNoAccess() {
        // recordAccess commits in its own transaction: the state has to be refused before it.
        User user = userIn(AccountStatus.PENDING_COURSE, "suspaccess" + SUF);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);

        assertThat(capture(() -> auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode())).getType())
                .isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);
        assertThat(profileDetails.findByUserIdAndDeletedAtIsNull(user.getId())
                .map(UserProfileDetails::getLastAccessAt)).isEmpty();
    }

    @Test
    void aReactivatedAccountSignsInAgain() {
        User user = userIn(AccountStatus.PENDING_COURSE, "reactivated" + SUF);
        user.forceStatusForTest(AccountStatus.SUSPENDED);
        repo.saveAndFlush(user);
        assertThat(capture(() -> auth.login(user.getEmail(), PASSWORD)).getType())
                .isEqualTo(ErrorTypes.ACCOUNT_SUSPENDED);

        // Reloaded: the refused login above already bumped the row's version.
        User suspended = repo.findById(user.getId()).orElseThrow();
        suspended.reactivate();
        repo.saveAndFlush(suspended);

        assertThat(auth.login(user.getEmail(), PASSWORD).challengeId()).isNotNull();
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

    private static String refreshJti(String refreshToken) {
        return refreshToken;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Refresh-token rotation keeps each independently active session on its sid. */
class SingleSessionRefreshIT extends AbstractIntegrationTest {

    /**
     * MySQL and Redis are shared singletons with NO cleanup between classes
     * (AbstractIntegrationTest). With fixed addresses, any other batch that
     * uses one of them, or a repeated run in the same JVM, causes a duplicate
     * key 409 in the fixture INSERT that looks like a failure in the code under
     * test.
     */
    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";

    @Autowired AuthService auth;
    @Autowired TokenStore store;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;
    @Autowired StringRedisTemplate redis;
    @Autowired JwtProperties jwt;

    private UUID createUser(String email) {
        User user = User.create("A", "A", email, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user).getId();
    }

    @Test
    void refreshDoesNotGenerateANewSessionIdOrWriteToRedis() throws Exception {
        UUID id = createUser("ref1" + SUF);
        TokenResponse tokens1 = auth.issueTokenPair(id);
        String sid = store.findSessionId(id).orElseThrow();

        TokenResponse tokens2 = auth.refresh(tokens1.refreshToken());

        assertThat(SignedJWT.parse(tokens2.accessToken()).getJWTClaimsSet().getStringClaim("sid"))
                .isEqualTo(sid);
        assertThat(store.findSessionId(id)).contains(sid);   // the key did not change
    }

    @Test
    void eachConcurrentSessionCanRefreshIndependently() {
        // A is logged in, B logs in, and both sessions remain active.
        UUID id = createUser("ref2" + SUF);
        TokenResponse fromA = auth.issueTokenPair(id);
        TokenResponse fromB = auth.issueTokenPair(id);

        assertThat(auth.refresh(fromA.refreshToken()).accessToken()).isNotBlank();
        assertThat(auth.refresh(fromB.refreshToken()).accessToken()).isNotBlank();
    }

    @Test
    void reusingARotatedRefreshTokenRevokesTheEntireFamily() {
        UUID id = createUser("ref3" + SUF);
        TokenResponse tokens1 = auth.issueTokenPair(id);
        TokenResponse tokens2 = auth.refresh(tokens1.refreshToken());   // tokens1 is now rotated
        TokenResponse tokens3 = auth.refresh(tokens2.refreshToken());   // and its successor was used

        // A theft signal: somebody else holds the old refresh token.
        assertThatThrownBy(() -> auth.refresh(tokens1.refreshToken())).isInstanceOf(ApiException.class);
        // And the newest one dies too: the whole family was revoked.
        assertThatThrownBy(() -> auth.refresh(tokens3.refreshToken())).isInstanceOf(ApiException.class);
    }

    @Test
    void a_retry_whose_response_was_lost_gets_the_same_successor_and_keeps_the_session() {
        UUID id = createUser("ref3b" + SUF);
        TokenResponse tokens1 = auth.issueTokenPair(id);
        TokenResponse lost = auth.refresh(tokens1.refreshToken());   // the browser never saw it

        TokenResponse retried = auth.refresh(tokens1.refreshToken());

        assertThat(retried.refreshToken()).isEqualTo(lost.refreshToken());
        assertThat(auth.refresh(retried.refreshToken()).accessToken()).isNotBlank();
    }

    @Test
    void refreshReloadsTheStatusFromTheDatabase() throws Exception {
        // DEC-23: this is what makes refreshing the propagation mechanism
        // fast when the account gains access.
        User user = User.create("A", "A", "ref4" + SUF,
                encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.activate();                       // PENDING_COURSE
        repo.saveAndFlush(user);

        TokenResponse tokens1 = auth.issueTokenPair(user.getId());
        assertThat(SignedJWT.parse(tokens1.accessToken()).getJWTClaimsSet().getStringClaim("est"))
                .isEqualTo("PENDING_COURSE");

        user.activateAfterCourseValidation();
        repo.saveAndFlush(user);

        TokenResponse tokens2 = auth.refresh(tokens1.refreshToken());
        assertThat(SignedJWT.parse(tokens2.accessToken()).getJWTClaimsSet().getStringClaim("est"))
                .isEqualTo("ACTIVE");      // without logging in again
    }

    /**
     * Session keys used to be written with no expiry at all, which left one
     * immortal key per person who ever logged in and never logged out — and the
     * AOF carried them across restarts.
     *
     * The bound is the refresh lifetime, because a refresh token is the
     * longest-lived thing that can name a session: past that, nothing can reach
     * the key anyway.
     */
    @Test
    void the_session_key_expires_with_the_refresh_lifetime() {
        UUID id = createUser("ttl1" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);
        String sid = store.refresh(refreshJti(tokens.refreshToken())).orElseThrow().sid();

        Long ttl = redis.getExpire("session:" + id + ":" + sid, TimeUnit.SECONDS);

        assertThat(ttl).isNotNull().isPositive()
                .isLessThanOrEqualTo(jwt.refreshTtl().toSeconds());
    }

    /**
     * And it SLIDES. Without this, a session would die exactly 7 days after
     * login even while being refreshed daily — the refresh token issued on day
     * 6 is valid until day 13, so the key would vanish underneath a credential
     * that is still good, and step 3 of refresh would answer session-closed to
     * someone who never stopped using the app.
     *
     * EXPIRE only: the assertion on the sid proves refresh extends the same
     * session instead of creating a second one.
     */
    @Test
    void refreshing_slides_the_expiry_without_rewriting_the_sid() throws Exception {
        UUID id = createUser("ttl2" + SUF);
        TokenResponse tokens1 = auth.issueTokenPair(id);
        String sid = store.findSessionId(id).orElseThrow();

        // Bring the key close to death, as a week of elapsed time would.
        redis.expire("session:" + id + ":" + sid, Duration.ofSeconds(30));
        assertThat(redis.getExpire("session:" + id + ":" + sid, TimeUnit.SECONDS)).isLessThanOrEqualTo(30);

        auth.refresh(tokens1.refreshToken());

        assertThat(redis.getExpire("session:" + id + ":" + sid, TimeUnit.SECONDS))
                .isGreaterThan(30);
        assertThat(store.findSessionId(id)).contains(sid);   // the sid did NOT change
    }

    private static String refreshJti(String refreshToken) {
        return refreshToken;
    }
}

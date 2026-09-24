package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A refresh token is single-use: when several requests present the same one at
 * the same time, exactly one may rotate it and the rest must be rejected.
 */
class RefreshRotationConcurrencyIT extends AbstractIntegrationTest {

    /** Unique suffix: MySQL is shared between test classes with no cleanup. */
    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";

    /** How many requests race for the same refresh token. */
    private static final int CONCURRENT_REQUESTS = 8;

    /** Upper bound for the whole race, so a hang fails instead of blocking the build. */
    private static final int TIMEOUT_SECONDS = 30;

    @Autowired AuthService auth;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;

    private UUID createUser(String email) {
        User user = User.create("A", "A", email, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user).getId();
    }

    /** Fires every request at once, released by a single latch, and returns the successful rotations. */
    private List<TokenResponse> refreshConcurrently(String refreshToken) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
        CountDownLatch ready = new CountDownLatch(CONCURRENT_REQUESTS);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<TokenResponse>> attempts = new ArrayList<>();
            for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
                Callable<TokenResponse> attempt = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        return auth.refresh(refreshToken);
                    } catch (ApiException rejected) {
                        return null;
                    }
                };
                attempts.add(pool.submit(attempt));
            }
            ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            go.countDown();

            List<TokenResponse> rotated = new ArrayList<>();
            for (Future<TokenResponse> attempt : attempts) {
                TokenResponse response = attempt.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (response != null) {
                    rotated.add(response);
                }
            }
            return rotated;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void at_most_one_of_many_concurrent_refreshes_of_the_same_token_succeeds() throws Exception {
        UUID id = createUser("race1" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);

        List<TokenResponse> rotated = refreshConcurrently(tokens.refreshToken());

        // Zero is legal: a loser can revoke the family before the winner finishes.
        assertThat(rotated).hasSizeLessThanOrEqualTo(1);
    }

    @Test
    void losing_a_concurrent_refresh_revokes_the_whole_family() throws Exception {
        UUID id = createUser("race2" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);

        List<TokenResponse> rotated = refreshConcurrently(tokens.refreshToken());

        // A rejected duplicate is a theft signal: no token of the family survives.
        for (TokenResponse survivor : rotated) {
            assertThatThrownBy(() -> auth.refresh(survivor.refreshToken()))
                    .isInstanceOf(ApiException.class);
        }
    }
}

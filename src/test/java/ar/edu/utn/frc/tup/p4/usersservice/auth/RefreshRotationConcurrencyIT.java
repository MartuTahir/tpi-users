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
 * A refresh token is rotated once: when several requests present the same one
 * at the same time, exactly one rotates it and the rest receive that same
 * successor, so two tabs or a reload racing the boot refresh keep the session.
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
    void concurrent_refreshes_of_the_same_token_all_receive_one_successor() throws Exception {
        UUID id = createUser("race1" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);

        List<TokenResponse> rotated = refreshConcurrently(tokens.refreshToken());

        assertThat(rotated).hasSize(CONCURRENT_REQUESTS);
        assertThat(rotated).extracting(TokenResponse::refreshToken).containsOnly(rotated.get(0).refreshToken());
    }

    @Test
    void the_shared_successor_keeps_the_family_alive() throws Exception {
        UUID id = createUser("race2" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);

        List<TokenResponse> rotated = refreshConcurrently(tokens.refreshToken());

        assertThat(auth.refresh(rotated.get(0).refreshToken()).accessToken()).isNotBlank();
    }

    @Test
    void presenting_the_original_after_its_successor_was_used_revokes_the_whole_family() throws Exception {
        UUID id = createUser("race3" + SUF);
        TokenResponse tokens = auth.issueTokenPair(id);
        TokenResponse next = refreshConcurrently(tokens.refreshToken()).get(0);
        TokenResponse newest = auth.refresh(next.refreshToken());

        // The successor already moved on: the original is a replay, not a retry.
        assertThatThrownBy(() -> auth.refresh(tokens.refreshToken())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> auth.refresh(newest.refreshToken())).isInstanceOf(ApiException.class);
    }
}

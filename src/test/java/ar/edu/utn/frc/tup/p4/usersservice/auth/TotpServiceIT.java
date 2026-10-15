package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserRecoveryCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The TOTP service against real MySQL and Redis, with a clock the test moves. */
@Import(TotpServiceIT.TestClock.class)
class TotpServiceIT extends AbstractIntegrationTest {

    private static final String SUF = "@utn.edu.ar";
    private static final String PASSWORD = "validpassword1";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    /** Replaces the system clock for this test class only. */
    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(START);
        }
    }

    @Autowired TotpService totp;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTotpRepository totps;
    @Autowired UserRecoveryCodeRepository recoveryCodes;
    @Autowired SecretCipher cipher;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetClock() {
        clock.set(START);
    }

    private UUID newUser() {
        User user = User.create("Ana", "Perez", "totp" + UUID.randomUUID() + SUF, encoder.encode(PASSWORD),
                Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user).getId();
    }

    private byte[] secretOf(UUID userId) {
        return cipher.decrypt(userId, totps.findByUserIdAndDisabledAtIsNull(userId).orElseThrow().sealed());
    }

    private String codeNow(UUID userId) {
        return TotpGenerator.code(secretOf(userId), TotpGenerator.step(clock.instant()));
    }

    private String codeAt(UUID userId, long stepOffset) {
        return TotpGenerator.code(secretOf(userId), TotpGenerator.step(clock.instant()) + stepOffset);
    }

    /** Enrols and confirms, then moves to the next step so the confirming code is behind us. */
    private List<String> activate(UUID userId) {
        totp.setup(userId, PASSWORD);
        List<String> codes = totp.confirm(userId, codeNow(userId));
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        return codes;
    }

    private static void assertRejectedWith(Runnable action, URI type) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getType()).isEqualTo(type));
    }

    @Test
    void setupIssuesAPendingSecretAndTheUriForTheQr() {
        UUID user = newUser();

        TotpService.Enrolment enrolment = totp.setup(user, PASSWORD);

        assertThat(enrolment.secret()).matches("[A-Z2-7]{32}");
        assertThat(enrolment.otpauthUri()).startsWith("otpauth://totp/UTN%20FRC%20TUP:totp")
                .contains("secret=" + enrolment.secret()).contains("issuer=UTN%20FRC%20TUP");
        assertThat(totp.status(user)).isEqualTo(new TotpService.Status(false, true, 0));
        assertThat(totp.isActive(user)).isFalse();
    }

    @Test
    void theSecretIsStoredEncryptedAndMatchesWhatTheClientGot() {
        UUID user = newUser();

        TotpService.Enrolment enrolment = totp.setup(user, PASSWORD);

        assertThat(TotpGenerator.base32(secretOf(user))).isEqualTo(enrolment.secret());
        byte[] raw = jdbc.queryForObject("select secret_ciphertext from user_totp where user_id = ?",
                byte[].class, user.toString());
        assertThat(raw).isNotEqualTo(secretOf(user));
    }

    @Test
    void aSecondSetupBeforeConfirmingReplacesTheSecret() {
        UUID user = newUser();
        String first = totp.setup(user, PASSWORD).secret();

        String second = totp.setup(user, PASSWORD).secret();

        assertThat(second).isNotEqualTo(first);
        Integer rows = jdbc.queryForObject("select count(*) from user_totp where user_id = ?",
                Integer.class, user.toString());
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void aWrongCodeDoesNotConfirmAndWritesNothing() {
        UUID user = newUser();
        totp.setup(user, PASSWORD);

        assertRejectedWith(() -> totp.confirm(user, "000000"), ErrorTypes.INVALID_CODE);

        assertThat(totp.isActive(user)).isFalse();
        assertThat(recoveryCodes.countByUserIdAndUsedAtIsNull(user)).isZero();
    }

    @Test
    void confirmingWithoutASetupIsRefused() {
        assertRejectedWith(() -> totp.confirm(newUser(), "123456"), ErrorTypes.TOTP_SETUP_REQUIRED);
    }

    @Test
    void confirmingActivatesAndReturnsTenRecoveryCodesOnce() {
        UUID user = newUser();
        totp.setup(user, PASSWORD);

        List<String> codes = totp.confirm(user, codeNow(user));

        assertThat(codes).hasSize(10).doesNotHaveDuplicates()
                .allMatch(c -> c.matches("[2-9A-HJKMNP-Z]{5}-[2-9A-HJKMNP-Z]{5}"));
        assertThat(totp.isActive(user)).isTrue();
        assertThat(totp.status(user)).isEqualTo(new TotpService.Status(true, false, 10));
    }

    @Test
    void theStoredStepSurvivesTheEntityBeingSavedAfterwards() {
        UUID user = newUser();
        totp.setup(user, PASSWORD);
        long step = TotpGenerator.step(clock.instant());

        totp.confirm(user, codeNow(user));

        Long stored = jdbc.queryForObject("select last_used_step from user_totp where user_id = ?",
                Long.class, user.toString());
        assertThat(stored).isEqualTo(step);
    }

    @Test
    void theCodeThatConfirmedCannotBeReplayedAtLogin() {
        UUID user = newUser();
        totp.setup(user, PASSWORD);
        String code = codeNow(user);
        totp.confirm(user, code);

        assertRejectedWith(() -> totp.verifySecondFactor(user, code), ErrorTypes.INVALID_CODE);
    }

    @Test
    void setupIsRefusedWhileTotpIsActive() {
        UUID user = newUser();
        activate(user);

        assertRejectedWith(() -> totp.setup(user, PASSWORD), ErrorTypes.TOTP_ALREADY_ACTIVE);
    }

    @Test
    void aCodeWorksOnceAndTheNextOneWorksToo() {
        UUID user = newUser();
        activate(user);
        String code = codeNow(user);

        totp.verifySecondFactor(user, code);

        assertRejectedWith(() -> totp.verifySecondFactor(user, code), ErrorTypes.INVALID_CODE);
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        totp.verifySecondFactor(user, codeNow(user));
    }

    @Test
    void acceptsOneStepEitherSideAndRejectsTwo() {
        UUID user = newUser();
        activate(user);
        clock.advance(Duration.ofSeconds(10L * TotpGenerator.PERIOD_SECONDS));

        assertRejectedWith(() -> totp.verifySecondFactor(user, codeAt(user, 2)), ErrorTypes.INVALID_CODE);
        assertRejectedWith(() -> totp.verifySecondFactor(user, codeAt(user, -2)), ErrorTypes.INVALID_CODE);
        totp.verifySecondFactor(user, codeAt(user, 1));
    }

    @Test
    void aCodeFromBeforeTheLastAcceptedStepIsRejected() {
        UUID user = newUser();
        activate(user);
        clock.advance(Duration.ofSeconds(10L * TotpGenerator.PERIOD_SECONDS));
        totp.verifySecondFactor(user, codeAt(user, 1));

        assertRejectedWith(() -> totp.verifySecondFactor(user, codeAt(user, -1)), ErrorTypes.INVALID_CODE);
        assertRejectedWith(() -> totp.verifySecondFactor(user, codeAt(user, 0)), ErrorTypes.INVALID_CODE);
    }

    @Test
    void aRecoveryCodeWorksOnceInAnyFormat() {
        UUID user = newUser();
        String recovery = activate(user).get(0);

        totp.verifySecondFactor(user, recovery.toLowerCase());

        assertRejectedWith(() -> totp.verifySecondFactor(user, recovery), ErrorTypes.INVALID_CODE);
        assertThat(totp.status(user).recoveryCodesRemaining()).isEqualTo(9);
    }

    @Test
    void aMadeUpRecoveryCodeIsRejected() {
        UUID user = newUser();
        activate(user);

        assertRejectedWith(() -> totp.verifySecondFactor(user, "AAAAA-AAAAA"), ErrorTypes.INVALID_CODE);
        assertRejectedWith(() -> totp.verifySecondFactor(user, "nonsense"), ErrorTypes.INVALID_CODE);
    }

    @Test
    void regeneratingReplacesTheSetAndTheOldCodesStopWorking() {
        UUID user = newUser();
        List<String> old = activate(user);

        List<String> fresh = totp.regenerateRecoveryCodes(user, codeNow(user));

        assertThat(fresh).hasSize(10);
        assertThat(new HashSet<>(fresh)).doesNotContainAnyElementsOf(old);
        assertThat(totp.status(user).recoveryCodesRemaining()).isEqualTo(10);
        assertRejectedWith(() -> totp.verifySecondFactor(user, old.get(0)), ErrorTypes.INVALID_CODE);
        totp.verifySecondFactor(user, fresh.get(0));
    }

    @Test
    void aRecoveryCodeCannotMintMoreRecoveryCodes() {
        UUID user = newUser();
        List<String> codes = activate(user);

        assertRejectedWith(() -> totp.regenerateRecoveryCodes(user, codes.get(0)), ErrorTypes.INVALID_CODE);
        assertThat(totp.status(user).recoveryCodesRemaining()).isEqualTo(10);
    }

    @Test
    void regeneratingNeedsTotpToBeActive() {
        assertRejectedWith(() -> totp.regenerateRecoveryCodes(newUser(), "123456"), ErrorTypes.TOTP_NOT_ACTIVE);
    }

    @Test
    void aWrongPasswordDoesNotDisableAndDoesNotBurnTheCode() {
        UUID user = newUser();
        activate(user);
        String code = codeNow(user);

        assertRejectedWith(() -> totp.disable(user, "wrong-password", code), ErrorTypes.INVALID_PASSWORD);

        assertThat(totp.isActive(user)).isTrue();
        totp.verifySecondFactor(user, code);
    }

    @Test
    void aWrongCodeDoesNotDisable() {
        UUID user = newUser();
        activate(user);

        assertRejectedWith(() -> totp.disable(user, PASSWORD, "000000"), ErrorTypes.INVALID_CODE);

        assertThat(totp.isActive(user)).isTrue();
    }

    @Test
    void disablingKeepsTheRowRetiresTheRecoveryCodesAndAllowsANewSetup() {
        UUID user = newUser();
        activate(user);
        String before = totp.status(user).enabled() ? TotpGenerator.base32(secretOf(user)) : "";

        totp.disable(user, PASSWORD, codeNow(user));

        assertThat(totp.isActive(user)).isFalse();
        assertThat(totp.status(user)).isEqualTo(new TotpService.Status(false, false, 0));
        Integer rows = jdbc.queryForObject("select count(*) from user_totp where user_id = ? and disabled_at is not null",
                Integer.class, user.toString());
        assertThat(rows).isEqualTo(1);
        assertThat(recoveryCodes.countByUserIdAndUsedAtIsNull(user)).isZero();
        assertThat(totp.setup(user, PASSWORD).secret()).isNotEqualTo(before);
    }

    @Test
    void aRecoveryCodeCanDisable() {
        UUID user = newUser();
        List<String> codes = activate(user);

        totp.disable(user, PASSWORD, codes.get(0));

        assertThat(totp.isActive(user)).isFalse();
    }

    @Test
    void disablingNeedsTotpToBeActive() {
        assertRejectedWith(() -> totp.disable(newUser(), PASSWORD, "123456"), ErrorTypes.TOTP_NOT_ACTIVE);
    }

    @Test
    void repeatedWrongCodesLockTheUserOut() {
        UUID user = newUser();
        activate(user);

        boolean locked = false;
        for (int i = 0; i < 12 && !locked; i++) {
            try {
                totp.verifySecondFactor(user, "000000");
            } catch (ApiException e) {
                locked = ErrorTypes.TOO_MANY_ATTEMPTS.equals(e.getType());
            }
        }

        assertThat(locked).as("a lock appears after repeated failures").isTrue();
        assertRejectedWith(() -> totp.verifySecondFactor(user, codeNow(user)), ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    @Test
    void twoRequestsWithTheSameCodeLetExactlyOneIn() throws Exception {
        UUID user = newUser();
        activate(user);
        String code = codeNow(user);
        int racers = 6;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(racers);
        try {
            List<java.util.concurrent.Future<Boolean>> results = new java.util.ArrayList<>();
            for (int i = 0; i < racers; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        totp.verifySecondFactor(user, code);
                        return true;
                    } catch (ApiException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int winners = 0;
            for (java.util.concurrent.Future<Boolean> result : results) {
                winners += result.get() ? 1 : 0;
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private void exhaust(Runnable attempt) {
        for (int i = 0; i < 12; i++) {
            try {
                attempt.run();
            } catch (ApiException e) {
                if (ErrorTypes.TOO_MANY_ATTEMPTS.equals(e.getType())) {
                    return;
                }
            }
        }
        throw new AssertionError("no lock appeared after repeated failures");
    }

    /** Runs the same call from several threads at once and returns what each one got or threw. */
    private List<Object> concurrently(int threads, Callable<Object> call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private void assertOnlyDomainConflicts(List<Object> results) {
        assertThat(results.stream().filter(r -> r instanceof TotpService.Enrolment).count())
                .as("one setup wins").isGreaterThanOrEqualTo(1);
        results.stream().filter(r -> !(r instanceof TotpService.Enrolment)).forEach(r ->
                assertThat(r).as("a loser gets a domain error, never a server error")
                        .isInstanceOfSatisfying(ApiException.class,
                                e -> assertThat(e.getType()).isEqualTo(ErrorTypes.TOTP_SETUP_CONFLICT)));
    }

    @Test
    void setupNeedsThePasswordAndStoresNothingWithoutIt() {
        UUID user = newUser();

        assertRejectedWith(() -> totp.setup(user, "wrong-password"), ErrorTypes.INVALID_PASSWORD);

        assertThat(totp.status(user)).isEqualTo(new TotpService.Status(false, false, 0));
        Integer rows = jdbc.queryForObject("select count(*) from user_totp where user_id = ?",
                Integer.class, user.toString());
        assertThat(rows).isZero();
    }

    @Test
    void repeatedWrongPasswordsAtSetupLockTheSignedInOperationsOut() {
        UUID user = newUser();

        exhaust(() -> totp.setup(user, "wrong-password"));

        assertRejectedWith(() -> totp.setup(user, PASSWORD), ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    @Test
    void theLoginLockoutDoesNotBlockTheOwnerManagingTheEnrolment() {
        UUID user = newUser();
        activate(user);

        exhaust(() -> totp.verifySecondFactor(user, "000000"));

        assertRejectedWith(() -> totp.verifySecondFactor(user, codeNow(user)), ErrorTypes.TOO_MANY_ATTEMPTS);
        assertThat(totp.regenerateRecoveryCodes(user, codeNow(user))).hasSize(10);
    }

    @Test
    void theManagementLockoutDoesNotBlockTheLogin() {
        UUID user = newUser();
        activate(user);

        exhaust(() -> totp.regenerateRecoveryCodes(user, "000000"));

        assertRejectedWith(() -> totp.regenerateRecoveryCodes(user, codeNow(user)), ErrorTypes.TOO_MANY_ATTEMPTS);
        totp.verifySecondFactor(user, codeNow(user));
    }

    @Test
    void concurrentFirstSetupsNeverEndInAServerError() throws Exception {
        UUID user = newUser();

        assertOnlyDomainConflicts(concurrently(4, () -> totp.setup(user, PASSWORD)));

        Integer rows = jdbc.queryForObject("select count(*) from user_totp where user_id = ?",
                Integer.class, user.toString());
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void concurrentSetupsOverAPendingRowNeverEndInAServerError() throws Exception {
        UUID user = newUser();
        totp.setup(user, PASSWORD);

        assertOnlyDomainConflicts(concurrently(4, () -> totp.setup(user, PASSWORD)));

        assertThat(totp.status(user)).isEqualTo(new TotpService.Status(false, true, 0));
        assertThat(secretOf(user)).hasSize(20);
    }

    @Test
    void rowsAreStampedWithTheInjectedClock() {
        UUID user = newUser();
        totp.setup(user, PASSWORD);
        assertThat(totps.findByUserIdAndDisabledAtIsNull(user).orElseThrow().getCreatedAt()).isEqualTo(START);

        clock.advance(Duration.ofMinutes(7));
        Instant confirmedAt = clock.instant();
        totp.confirm(user, codeNow(user));

        assertThat(totps.findByUserIdAndDisabledAtIsNull(user).orElseThrow().getConfirmedAt()).isEqualTo(confirmedAt);
        assertThat(recoveryCodes.findAll()).filteredOn(c -> c.getUserId().equals(user))
                .hasSize(10).allSatisfy(c -> assertThat(c.getCreatedAt()).isEqualTo(confirmedAt));
    }

    @Test
    void aReplayedCodeIsRefusedButDoesNotCountTowardTheLoginLockout() {
        UUID user = newUser();
        activate(user);
        String used = codeNow(user);
        totp.verifySecondFactor(user, used);

        for (int i = 0; i < 12; i++) {
            assertRejectedWith(() -> totp.verifySecondFactor(user, used), ErrorTypes.INVALID_CODE);
        }

        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        totp.verifySecondFactor(user, codeNow(user));
    }

    @Test
    void aReplayedCodeDoesNotCountTowardTheManagementLockoutEither() {
        UUID user = newUser();
        activate(user);
        String used = codeNow(user);
        totp.verifySecondFactor(user, used);

        for (int i = 0; i < 12; i++) {
            assertRejectedWith(() -> totp.regenerateRecoveryCodes(user, used), ErrorTypes.INVALID_CODE);
        }

        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        assertThat(totp.regenerateRecoveryCodes(user, codeNow(user))).hasSize(10);
    }

    @Test
    void aWrongCodeStillCountsTowardTheLockout() {
        UUID user = newUser();
        activate(user);
        totp.verifySecondFactor(user, codeNow(user));
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));

        exhaust(() -> totp.verifySecondFactor(user, "000000"));

        assertRejectedWith(() -> totp.verifySecondFactor(user, codeNow(user)), ErrorTypes.TOO_MANY_ATTEMPTS);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserRecoveryCode;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserRecoveryCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The TOTP tables: shape, the one-active-row rule and the atomic updates. */
class TotpRepositoryIT extends AbstractIntegrationTest {

    @Autowired private UserTotpRepository totps;
    @Autowired private UserRecoveryCodeRepository recoveryCodes;
    @Autowired private SecretCipher cipher;
    @Autowired private JdbcTemplate jdbc;

    private UserTotp pendingFor(UUID userId) {
        return UserTotp.pending(userId, cipher.encrypt(userId, TotpGenerator.generateSecret()), Instant.now());
    }

    @Test
    void tablesAreNotAuditedAndCarryTheDocumentedColumns() {
        Set<String> totpColumns = columnsOf("user_totp");
        assertThat(totpColumns).contains("id", "user_id", "secret_ciphertext", "nonce", "key_version",
                "status", "last_used_step", "confirmed_at", "disabled_at", "active_user_id", "lock_version");
        assertThat(columnsOf("user_recovery_code"))
                .contains("id", "user_id", "code_hash", "used_at", "lock_version");
        assertThat(columnsOf("user_totp_audit")).isEmpty();
    }

    @Test
    void storesTheSecretAsEncryptedBytesAndReadsItBack() {
        UUID user = UUID.randomUUID();
        byte[] secret = TotpGenerator.generateSecret();
        totps.saveAndFlush(UserTotp.pending(user, cipher.encrypt(user, secret), Instant.now()));

        UserTotp found = totps.findByUserIdAndDisabledAtIsNull(user).orElseThrow();

        assertThat(found.getStatus()).isEqualTo(UserTotp.Status.PENDING);
        assertThat(cipher.decrypt(user, found.sealed())).isEqualTo(secret);
        byte[] raw = jdbc.queryForObject(
                "select secret_ciphertext from user_totp where user_id = ?", byte[].class, user.toString());
        assertThat(raw).isNotEqualTo(secret).hasSize(secret.length + 16);
    }

    @Test
    void aUserCanHaveOnlyOneEnrolmentThatIsNotDisabled() {
        UUID user = UUID.randomUUID();
        totps.saveAndFlush(pendingFor(user));

        assertThatThrownBy(() -> totps.saveAndFlush(pendingFor(user)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void disablingKeepsTheRowAndFreesTheUserForANewEnrolment() {
        UUID user = UUID.randomUUID();
        UserTotp first = totps.saveAndFlush(pendingFor(user));
        first.activate(Instant.now());
        first.disable(Instant.now());
        totps.saveAndFlush(first);

        assertThat(totps.findByUserIdAndDisabledAtIsNull(user)).isEmpty();
        totps.saveAndFlush(pendingFor(user));

        assertThat(totps.findByUserIdAndDisabledAtIsNull(user)).isPresent();
        Integer rows = jdbc.queryForObject(
                "select count(*) from user_totp where user_id = ?", Integer.class, user.toString());
        assertThat(rows).isEqualTo(2);
    }

    @Test
    void reportsWhetherAnActiveEnrolmentExists() {
        UUID user = UUID.randomUUID();
        UserTotp totp = totps.saveAndFlush(pendingFor(user));
        assertThat(totps.existsByUserIdAndStatusAndDisabledAtIsNull(user, UserTotp.Status.ACTIVE)).isFalse();

        totp.activate(Instant.now());
        totps.saveAndFlush(totp);

        assertThat(totps.existsByUserIdAndStatusAndDisabledAtIsNull(user, UserTotp.Status.ACTIVE)).isTrue();
        assertThat(totps.existsByUserIdAndStatusAndDisabledAtIsNull(UUID.randomUUID(), UserTotp.Status.ACTIVE))
                .isFalse();
    }

    @Test
    void aStepIsAcceptedOnlyIfItIsNewerThanTheLastOne() {
        UserTotp totp = totps.saveAndFlush(pendingFor(UUID.randomUUID()));

        assertThat(totps.advanceLastUsedStep(totp.getId(), 100)).isEqualTo(1);
        assertThat(totps.advanceLastUsedStep(totp.getId(), 100)).as("same step").isZero();
        assertThat(totps.advanceLastUsedStep(totp.getId(), 99)).as("older step").isZero();
        assertThat(totps.advanceLastUsedStep(totp.getId(), 101)).isEqualTo(1);
    }

    @Test
    void aDisabledEnrolmentAcceptsNoStep() {
        UserTotp totp = totps.saveAndFlush(pendingFor(UUID.randomUUID()));
        totp.disable(Instant.now());
        totps.saveAndFlush(totp);

        assertThat(totps.advanceLastUsedStep(totp.getId(), 100)).isZero();
    }

    @Test
    void ofTwoConcurrentRequestsWithTheSameCodeExactlyOneWins() throws Exception {
        UserTotp totp = totps.saveAndFlush(pendingFor(UUID.randomUUID()));
        int racers = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(racers);
        try {
            List<Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < racers; i++) {
                Callable<Integer> attempt = () -> {
                    start.await();
                    return totps.advanceLastUsedStep(totp.getId(), 500);
                };
                results.add(pool.submit(attempt));
            }
            start.countDown();
            int winners = 0;
            for (Future<Integer> result : results) {
                winners += result.get();
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRecoveryCodeIsConsumedOnce() {
        UUID user = UUID.randomUUID();
        recoveryCodes.saveAndFlush(UserRecoveryCode.create(user, "a".repeat(64), Instant.now()));

        assertThat(recoveryCodes.consume(user, "a".repeat(64), Instant.now())).isEqualTo(1);
        assertThat(recoveryCodes.consume(user, "a".repeat(64), Instant.now())).isZero();
        assertThat(recoveryCodes.consume(user, "b".repeat(64), Instant.now())).as("unknown").isZero();
    }

    @Test
    void aRecoveryCodeBelongsToItsUser() {
        UUID owner = UUID.randomUUID();
        recoveryCodes.saveAndFlush(UserRecoveryCode.create(owner, "c".repeat(64), Instant.now()));

        assertThat(recoveryCodes.consume(UUID.randomUUID(), "c".repeat(64), Instant.now())).isZero();
        assertThat(recoveryCodes.countByUserIdAndUsedAtIsNull(owner)).isEqualTo(1);
    }

    @Test
    void retiringKeepsTheRowsAndLeavesNothingUsable() {
        UUID user = UUID.randomUUID();
        recoveryCodes.saveAndFlush(UserRecoveryCode.create(user, "d".repeat(64), Instant.now()));
        recoveryCodes.saveAndFlush(UserRecoveryCode.create(user, "e".repeat(64), Instant.now()));
        recoveryCodes.consume(user, "d".repeat(64), Instant.now());

        assertThat(recoveryCodes.retireUnused(user, Instant.now())).isEqualTo(1);

        assertThat(recoveryCodes.countByUserIdAndUsedAtIsNull(user)).isZero();
        Integer rows = jdbc.queryForObject(
                "select count(*) from user_recovery_code where user_id = ?", Integer.class, user.toString());
        assertThat(rows).isEqualTo(2);
    }

    @Test
    void theSameHashCannotBeStoredTwiceForOneUser() {
        UUID user = UUID.randomUUID();
        recoveryCodes.saveAndFlush(UserRecoveryCode.create(user, "f".repeat(64), Instant.now()));

        assertThatThrownBy(() -> recoveryCodes.saveAndFlush(UserRecoveryCode.create(user, "f".repeat(64), Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Set<String> columnsOf(String table) {
        return jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = database() and table_name = ?
                """, String.class, table).stream().collect(Collectors.toSet());
    }
}

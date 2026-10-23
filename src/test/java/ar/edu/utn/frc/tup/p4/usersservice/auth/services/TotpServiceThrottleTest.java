package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle.Bucket;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.BackupMailbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Which operations clear the counter of the signed-in TOTP operations. Only the ones that end
 * well and prove something do; a setup must not, or repeating it would reset the count of
 * confirms.
 */
class TotpServiceThrottleTest {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final String PASSWORD = "validpassword1";

    private final UserTotpRepository totps = mock(UserTotpRepository.class);
    private final RecoveryCodeService recoveryCodes = mock(RecoveryCodeService.class);
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final TotpThrottle throttle = mock(TotpThrottle.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UUID user = UUID.randomUUID();
    private final TotpAudit audit = mock(TotpAudit.class);
    private final TotpService service = new TotpService(totps, recoveryCodes, cipher,
            new TotpProperties(null, "UTN FRC TUP", 1), throttle, credentials, clock, audit);

    @BeforeEach
    void everythingIsRight() {
        when(cipher.decrypt(any(), any())).thenAnswer(call -> SECRET.clone());
        when(cipher.encrypt(any(), any())).thenReturn(new SecretCipher.Sealed(new byte[16], new byte[12], 1));
        when(totps.advanceLastUsedStep(any(), anyLong())).thenReturn(1);
        when(credentials.verifyPasswordOf(user, PASSWORD)).thenReturn(true);
        when(credentials.backupMailbox(user)).thenReturn(new BackupMailbox("a@example.com", "A", null, false));
        when(recoveryCodes.issue(user)).thenReturn(List.of("AAAAA-BBBBB"));
    }

    private UserTotp pending() {
        return UserTotp.pending(user, new SecretCipher.Sealed(new byte[16], new byte[12], 1), clock.instant());
    }

    @Test
    void a_setup_counts_as_an_attempt_and_does_not_clear_the_counter() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.empty());

        service.setup(user, PASSWORD);

        verify(throttle).check(user, Bucket.MANAGE);
        verify(throttle, never()).clear(any(), any());
    }

    @Test
    void repeating_the_setup_over_a_pending_one_still_does_not_clear_the_counter() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(pending()));

        service.setup(user, PASSWORD);
        service.setup(user, PASSWORD);

        verify(throttle, never()).clear(any(), any());
    }

    private UserTotp active(long lastUsedStep) {
        UserTotp totp = pending();
        totp.activate(clock.instant());
        ReflectionTestUtils.setField(totp, "lastUsedStep", lastUsedStep);
        return totp;
    }

    private String currentCode() {
        return TotpGenerator.code(SECRET, TotpGenerator.step(clock.instant()));
    }

    // ---- the replay check ----

    @Test
    void a_replay_is_refused_through_its_own_bucket_and_does_not_count_for_the_login() {
        when(totps.findByUserIdAndDisabledAtIsNull(user))
                .thenReturn(Optional.of(active(TotpGenerator.step(clock.instant()))));

        assertThatThrownBy(() -> service.verifySecondFactor(user, currentCode()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_CODE));

        verify(throttle).check(user, Bucket.REPLAY);
        verify(throttle, never()).check(user, Bucket.LOGIN);
    }

    @Test
    void past_the_replay_limit_the_secret_is_not_even_decrypted() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(active(0)));
        doThrow(ApiException.tooManyAttempts(java.time.Duration.ofSeconds(30)))
                .when(throttle).check(user, Bucket.REPLAY);

        assertThatThrownBy(() -> service.verifySecondFactor(user, currentCode()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.TOO_MANY_ATTEMPTS));

        verify(cipher, never()).decrypt(any(), any());
        verify(throttle, never()).check(user, Bucket.LOGIN);
    }

    @Test
    void a_recovery_code_does_not_go_through_the_replay_bucket() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(active(0)));

        service.verifySecondFactor(user, "ABCDE-FGHIJ");

        verify(throttle, never()).check(user, Bucket.REPLAY);
        verify(throttle).check(user, Bucket.LOGIN);
    }

    @Test
    void a_second_factor_that_succeeds_clears_the_login_and_the_replay_counters() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(active(0)));

        service.verifySecondFactor(user, currentCode());

        verify(throttle).clear(user, Bucket.LOGIN);
        verify(throttle).clear(user, Bucket.REPLAY);
    }

    @Test
    void a_confirm_that_succeeds_clears_the_counter() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(pending()));
        String code = TotpGenerator.code(SECRET, TotpGenerator.step(clock.instant()));

        service.confirm(user, code);

        verify(throttle).clear(user, Bucket.MANAGE);
    }

    @Test
    void a_confirm_that_succeeds_reports_that_the_second_factor_is_on() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(pending()));

        service.confirm(user, TotpGenerator.code(SECRET, TotpGenerator.step(clock.instant())));

        verify(audit).enabled(user, clock.instant());
    }

    @Test
    void a_disable_that_succeeds_reports_that_the_second_factor_is_off() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(active(0)));

        service.disable(user, PASSWORD, currentCode());

        verify(audit).disabled(user, clock.instant());
    }

    @Test
    void new_recovery_codes_are_reported() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(active(0)));

        service.regenerateRecoveryCodes(user, currentCode());

        verify(audit).recoveryCodesRegenerated(user, clock.instant());
    }

    @Test
    void a_rejected_confirm_reports_nothing() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(pending()));

        assertThatThrownBy(() -> service.confirm(user, "000000")).isInstanceOf(ApiException.class);

        verify(audit, never()).enabled(any(), any());
    }
}

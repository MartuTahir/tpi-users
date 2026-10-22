package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle.Bucket;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.BackupMailbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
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
    private final TotpService service = new TotpService(totps, recoveryCodes, cipher,
            new TotpProperties(null, "UTN FRC TUP", 1), throttle, credentials, clock);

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

    @Test
    void a_confirm_that_succeeds_clears_the_counter() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(pending()));
        String code = TotpGenerator.code(SECRET, TotpGenerator.step(clock.instant()));

        service.confirm(user, code);

        verify(throttle).clear(user, Bucket.MANAGE);
    }
}

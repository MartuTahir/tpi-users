package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/**
 * When a second tab changes the same enrolment, the optimistic lock fails while
 * the write is flushed. That has to reach the person as a conflict to retry,
 * not as a server error, and before anything else is spent or issued.
 */
class TotpServiceConflictTest {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final String PASSWORD = "validpassword1";

    private final UserTotpRepository totps = mock(UserTotpRepository.class);
    private final RecoveryCodeService recoveryCodes = mock(RecoveryCodeService.class);
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UUID user = UUID.randomUUID();
    private final TotpService service = new TotpService(totps, recoveryCodes, cipher,
            new TotpProperties(null, "UTN FRC TUP", 1), mock(TotpThrottle.class), credentials, clock,
            mock(TotpAudit.class));

    private String code() {
        return TotpGenerator.code(SECRET, TotpGenerator.step(clock.instant()));
    }

    private UserTotp enrolment(boolean active) {
        UserTotp totp = UserTotp.pending(user, new SecretCipher.Sealed(new byte[16], new byte[12], 1), clock.instant());
        if (active) {
            totp.activate(clock.instant());
        }
        return totp;
    }

    @BeforeEach
    void theCodeIsRight() {
        when(cipher.decrypt(any(), any())).thenAnswer(call -> SECRET.clone());
        when(totps.advanceLastUsedStep(any(), anyLong())).thenReturn(1);
        when(credentials.verifyPasswordOf(user, PASSWORD)).thenReturn(true);
        when(totps.saveAndFlush(any())).thenThrow(new ObjectOptimisticLockingFailureException(UserTotp.class, user));
    }

    private static void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getType()).isEqualTo(ErrorTypes.TOTP_SETUP_CONFLICT));
    }

    @Test
    void confirmingWhileAnotherTabChangedTheRowIsAConflictAndIssuesNoCodes() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(enrolment(false)));

        assertConflict(() -> service.confirm(user, code()));

        verify(recoveryCodes, never()).issue(any());
    }

    @Test
    void disablingWhileAnotherTabChangedTheRowIsAConflictAndRetiresNoCodes() {
        when(totps.findByUserIdAndDisabledAtIsNull(user)).thenReturn(Optional.of(enrolment(true)));

        assertConflict(() -> service.disable(user, PASSWORD, code()));

        verify(recoveryCodes, never()).retireUnused(any(), any());
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AdminEmergencyCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyAudit.TransientRejection;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The admission of an emergency code at login: who is turned away before any durable work.
 * The consumption itself, with its audit and its transaction, lives in
 * {@code AdminEmergencyRecoveryIT}.
 */
class AdminEmergencyRecoveryServiceTest {

    private static final String CHALLENGE = "challenge-1";
    private static final String CODE = "EM-ABCD-EFGH";

    private final UUID owner = UUID.randomUUID();

    private CredentialService credentials;
    private AdminEmergencyAudit audit;
    private EphemeralTokenService ephemeral;
    private TotpThrottle throttle;
    private AdminEmergencyRecoveryService service;

    @BeforeEach
    void setUp() {
        credentials = mock(CredentialService.class);
        audit = mock(AdminEmergencyAudit.class);
        ephemeral = mock(EphemeralTokenService.class);
        throttle = mock(TotpThrottle.class);
        service = new AdminEmergencyRecoveryService(mock(AdminEmergencyCodeRepository.class),
                mock(AdminEmergencyCredentials.class), credentials, audit,
                Clock.fixed(Instant.parse("2026-10-22T12:00:00Z"), ZoneOffset.UTC), ephemeral, throttle);
        when(ephemeral.find("desafio:platform:" + CHALLENGE)).thenReturn(Optional.of(owner.toString()));
    }

    @Test
    void an_account_that_is_not_an_administrator_leaves_no_audit_row_and_keeps_its_budget() {
        when(credentials.hasAdministratorRole(owner)).thenReturn(false);

        assertThatThrownBy(() -> service.consume(CHALLENGE, CODE))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_CODE));

        verifyNoInteractions(throttle);
        verify(audit, never()).commit(any());
        verify(audit, never()).write(any(), anyString(), any());
        verify(audit).observeRejection(TransientRejection.NOT_AN_ADMINISTRATOR);
    }

    @Test
    void an_administrator_goes_on_to_spend_its_budget_and_the_durable_consumption() {
        when(credentials.hasAdministratorRole(owner)).thenReturn(true);
        when(audit.commit(any())).thenReturn(owner);

        assertThat(service.consume(CHALLENGE, CODE)).isEqualTo(owner);

        verify(throttle).check(owner, TotpThrottle.Bucket.LOGIN);
        verify(audit).commit(any());
        verify(throttle).clear(owner, TotpThrottle.Bucket.LOGIN);
    }

    @Test
    void a_missing_challenge_is_still_refused_before_the_account_is_looked_at() {
        when(ephemeral.find("desafio:platform:" + CHALLENGE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.consume(CHALLENGE, CODE)).isInstanceOf(ApiException.class);

        verify(audit).observeRejection(TransientRejection.MISSING_PASSWORD_CHALLENGE);
        verify(credentials, never()).hasAdministratorRole(any());
    }
}

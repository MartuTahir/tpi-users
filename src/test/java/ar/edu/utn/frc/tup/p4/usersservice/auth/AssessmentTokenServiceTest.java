package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenAudit;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AssessmentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssessmentTokenServiceTest {

    private static final String CLIENT_ID = "practical-challenge-service";
    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID ATTEMPT_ID = UUID.randomUUID();
    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private ServiceClientRepository repository;
    private TokenService tokens;
    private AssessmentRevocationStore revocations;
    private AssessmentTokenService service;
    private AssessmentTokenAudit audit;

    @BeforeEach
    void setUp() {
        repository = mock(ServiceClientRepository.class);
        tokens = mock(TokenService.class);
        revocations = mock(AssessmentRevocationStore.class);
        ScopeCatalog catalog = new ScopeCatalog(
                "assessment.ingest:ingest-service,assessment.git:git-service,assessment.ai:ingest-service");
        JwtProperties jwt = new JwtProperties("users-service", Duration.ofMinutes(10),
                Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid",
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        audit = mock(AssessmentTokenAudit.class);
        service = new AssessmentTokenService(repository, tokens, catalog, jwt, revocations,
                Clock.fixed(NOW, ZoneOffset.UTC), audit);
        when(repository.findByClientIdAndDeletedAtIsNull(CLIENT_ID))
                .thenReturn(java.util.Optional.of(ServiceClient.create(CLIENT_ID, "hash", "test",
                        Set.of("assessment.ingest", "assessment.git", "assessment.submit"),
                        Set.of("assessment"))));
        when(tokens.signAssessmentToken(any())).thenReturn("opaque-signed-token");
    }

    @Test
    void issuesAnAssessmentTokenForTheExplicitlyGrantedClient() {
        Instant expiry = NOW.plusSeconds(3600);
        service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID, expiry, "ingest-service",
                Set.of("assessment.ingest"));

        ArgumentCaptor<TokenClaims> claims = ArgumentCaptor.forClass(TokenClaims.class);
        verify(tokens).signAssessmentToken(claims.capture());
        verify(revocations).authorize(ATTEMPT_ID, expiry.getEpochSecond(), 3600L);
        var order = inOrder(revocations, tokens);
        order.verify(revocations).authorize(ATTEMPT_ID, expiry.getEpochSecond(), 3600L);
        order.verify(tokens).signAssessmentToken(any());
        assertThat(claims.getValue().tokenType()).isEqualTo("assessment");
        assertThat(claims.getValue().tokenSubject()).isEqualTo(STUDENT_ID.toString());
        assertThat(claims.getValue().tokenAttemptId()).isEqualTo(ATTEMPT_ID.toString());
        assertThat(claims.getValue().tokenAudience()).isEqualTo("ingest-service");
        assertThat(claims.getValue().serializedScope()).isEqualTo("assessment.ingest");
        assertThat(claims.getValue().assessmentExpiry()).isEqualTo(expiry);
    }

    @Test
    void failedRevocationWriteDoesNotCallSigner() {
        doThrow(new IllegalStateException("redis unavailable")).when(revocations)
                .authorize(ATTEMPT_ID, NOW.plusSeconds(60).getEpochSecond(), 60L);

        assertThatThrownBy(() -> service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(60), "ingest-service", Set.of("assessment.ingest")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    assertThat(((ApiException) error).getStatus().value()).isEqualTo(503);
                    assertThat(((ApiException) error).getType().toString()).contains("storage-unavailable");
                });
        verify(tokens, never()).signAssessmentToken(any());
    }

    @Test
    void rejectsExpiryThatProducesZeroWholeSecondTtl() {
        ScopeCatalog catalog = new ScopeCatalog(
                "assessment.ingest:ingest-service,assessment.git:git-service,assessment.ai:ingest-service");
        JwtProperties jwt = new JwtProperties("users-service", Duration.ofMinutes(10),
                Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid",
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        AssessmentTokenService fractionalClockService = new AssessmentTokenService(repository, tokens,
                catalog, jwt, revocations,
                Clock.fixed(NOW.plusMillis(500), ZoneOffset.UTC), mock(AssessmentTokenAudit.class));

        assertThatThrownBy(() -> fractionalClockService.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(1), "ingest-service", Set.of("assessment.ingest")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
        verify(revocations, never()).authorize(any(), anyLong(), anyLong());
        verify(tokens, never()).signAssessmentToken(any());
    }

    @Test
    void signingFailureDoesNotReturnTokenAfterMarkerIsWritten() {
        when(tokens.signAssessmentToken(any())).thenThrow(new IllegalStateException("signing failed"));

        assertThatThrownBy(() -> service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(60), "ingest-service", Set.of("assessment.ingest")))
                .isInstanceOf(IllegalStateException.class);
        verify(revocations).authorize(ATTEMPT_ID, NOW.plusSeconds(60).getEpochSecond(), 60L);
    }

    @Test
    void revokeDelegatesToTheRevocationStore() {
        service.revoke(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID);

        verify(revocations).revoke(ATTEMPT_ID);
    }

    @Test
    void revokeDropsTheLivenessMarkerBeforeItReportsTheRevocation() {
        service.revoke(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID);

        var order = inOrder(revocations, audit);
        order.verify(revocations).revoke(ATTEMPT_ID);
        order.verify(audit).revoked(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID, NOW);
    }

    @Test
    void aFailedAuditNeverLeavesTheAttemptAlive() {
        doThrow(new IllegalStateException("outbox unavailable")).when(audit)
                .revoked(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID, NOW);

        assertThatThrownBy(() -> service.revoke(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID))
                .isInstanceOf(IllegalStateException.class);

        verify(revocations).revoke(ATTEMPT_ID);
    }

    @Test
    void revokeWithoutOrganizationIsRefusedBeforeAnythingChanges() {
        assertThatThrownBy(() -> service.revoke(CLIENT_ID, ATTEMPT_ID, null))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));

        verify(revocations, never()).revoke(any());
        verify(audit, never()).revoked(any(), any(), any(), any());
    }

    @Test
    void revokeRequiresPersistedAssessmentGrant() {
        when(repository.findByClientIdAndDeletedAtIsNull("other-service"))
                .thenReturn(java.util.Optional.of(ServiceClient.create("other-service", "hash", "test",
                        Set.of("assessment.ingest"))));

        assertThatThrownBy(() -> service.revoke("other-service", ATTEMPT_ID, ORGANIZATION_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
        verify(revocations, never()).revoke(any());
        verify(audit, never()).revoked(any(), any(), any(), any());
    }

    @Test
    void failedRevocationDeleteMapsToStorageUnavailable() {
        doThrow(new IllegalStateException("redis unavailable")).when(revocations).revoke(ATTEMPT_ID);

        assertThatThrownBy(() -> service.revoke(CLIENT_ID, ATTEMPT_ID, ORGANIZATION_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(503));
    }

    @Test
    void refusesClientWithoutPersistedAssessmentGrant() {
        when(repository.findByClientIdAndDeletedAtIsNull("other-service"))
                .thenReturn(java.util.Optional.of(ServiceClient.create("other-service", "hash", "test",
                        Set.of("assessment.ingest"))));

        assertThatThrownBy(() -> service.issue("other-service", STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(60), "ingest-service", Set.of("assessment.ingest")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));
        verify(tokens, never()).signAssessmentToken(any());
    }

    @Test
    void requiresScopesToBelongToTheAssessmentAllowlistAndClient() {
        assertInvalid(Set.of());
        assertInvalid(Set.of("INGEST"));
        assertInvalid(Set.of("assessment.ai"));
        assertInvalid(Set.of("assessment.submit"));
    }

    @Test
    void requiresRequestedAudienceToMatchAllConfiguredScopes() {
        assertThatThrownBy(() -> service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(60), "ingest-service",
                Set.of("assessment.ingest", "assessment.git")))
                .isInstanceOf(ApiException.class);
        verify(tokens, never()).signAssessmentToken(any());
    }

    @Test
    void rejectsExpiryOutsideWholeSecondEightHourWindow() {
        assertInvalidExpiry(NOW);
        assertInvalidExpiry(NOW.minusSeconds(1));
        assertInvalidExpiry(NOW.plus(Duration.ofHours(8)).plusSeconds(1));
        assertInvalidExpiry(NOW.plusSeconds(60).plusNanos(1));
        verify(tokens, never()).signAssessmentToken(any());
    }

    private void assertInvalid(Set<String> scopes) {
        assertThatThrownBy(() -> service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                NOW.plusSeconds(60), "ingest-service", scopes))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
        verify(tokens, never()).signAssessmentToken(any());
    }

    private void assertInvalidExpiry(Instant expiry) {
        assertThatThrownBy(() -> service.issue(CLIENT_ID, STUDENT_ID, ATTEMPT_ID,
                expiry, "ingest-service", Set.of("assessment.ingest")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
    }
}

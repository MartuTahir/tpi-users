package ar.edu.utn.frc.tup.p4.usersservice.auth.agent;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenExchangeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AgentPersonalAccessTokenRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenAudit;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenThrottle;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AgentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.AgentProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The rules of creating, listing, revoking and exchanging agent tokens, with no infrastructure. */
class AgentTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");
    private static final UUID USER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String PASSWORD = "Correct-Passw0rd!";

    private AgentPersonalAccessTokenRepository repository;
    private CredentialService credentials;
    private TotpService totp;
    private TotpThrottle totpThrottle;
    private AgentTokenThrottle throttle;
    private AgentRevocationStore revocations;
    private TokenService signer;
    private AgentTokenAudit audit;
    private AgentTokenService service;

    @BeforeEach
    void setUp() {
        repository = mock(AgentPersonalAccessTokenRepository.class);
        credentials = mock(CredentialService.class);
        totp = mock(TotpService.class);
        totpThrottle = mock(TotpThrottle.class);
        throttle = mock(AgentTokenThrottle.class);
        revocations = mock(AgentRevocationStore.class);
        signer = mock(TokenService.class);
        audit = mock(AgentTokenAudit.class);
        service = newService(false);
        when(credentials.verifyPasswordOf(USER, PASSWORD)).thenReturn(true);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                false, ORG));
        when(credentials.isOrganizationActive(ORG)).thenReturn(true);
        when(repository.save(any(AgentPersonalAccessToken.class))).thenAnswer(call -> call.getArgument(0));
        when(signer.signAgentToken(any())).thenReturn("signed.jwt.value");
    }

    private AgentTokenService newService(boolean rubricWrite) {
        JwtProperties jwt = new JwtProperties("users-service", Duration.ofMinutes(10), Duration.ofDays(7),
                Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid", Duration.ofSeconds(30), Duration.ofMinutes(10));
        return new AgentTokenService(repository, credentials, totp, totpThrottle, throttle, revocations, signer, jwt,
                new AgentProperties(rubricWrite, 5, 30, 90), audit, Clock.fixed(NOW, ZoneOffset.UTC),
                mock(PlatformTransactionManager.class));
    }

    private static CredentialService.TokenData account(List<Role> roles, AccountStatus status, boolean pwd,
                                                       boolean onb, UUID organization) {
        return new CredentialService.TokenData(roles, status, pwd, onb, organization);
    }

    private static AgentTokenCreateRequest request(List<String> scopes, Integer days, String code) {
        return new AgentTokenCreateRequest("Laptop", "claude-code", scopes, days, PASSWORD, code);
    }

    private AgentTokenCreateRequest valid() {
        return request(List.of("agent.read", "agent.draft"), 30, null);
    }

    private static AgentPersonalAccessToken storedToken(String secret, Instant expiresAt) {
        return AgentPersonalAccessToken.create(USER, ORG, "claude-code", "Laptop", TokenHashing.sha256Base64Url(secret),
                secret.substring(secret.length() - 4), new TreeSet<>(Set.of("agent.read", "agent.draft")),
                NOW.minusSeconds(3600), expiresAt);
    }

    // ---- creation ----

    @Test
    void createReturnsTheSecretOnceAndStoresOnlyItsHash() {
        AgentTokenCreateResponse response = service.create(USER, valid());

        ArgumentCaptor<AgentPersonalAccessToken> saved = ArgumentCaptor.forClass(AgentPersonalAccessToken.class);
        verify(repository).save(saved.capture());
        AgentPersonalAccessToken stored = saved.getValue();
        assertThat(response.token()).startsWith("tpi_agent_").hasSize(53);
        assertThat(response.token().substring("tpi_agent_".length())).matches("[A-Za-z0-9_-]{43}");
        assertThat(stored.getTokenHash()).isEqualTo(TokenHashing.sha256Base64Url(response.token())).hasSize(43);
        assertThat(stored.getTokenHint()).isEqualTo(response.token().substring(49));
        assertThat(stored.toString()).doesNotContain(stored.getTokenHash()).doesNotContain(response.token());
        assertThat(response.toString()).doesNotContain(response.token());
        assertThat(stored.getProfessorId()).isEqualTo(USER);
        assertThat(stored.getOrganizationId()).isEqualTo(ORG);
        assertThat(stored.getScopes()).containsExactly("agent.draft", "agent.read");
        assertThat(response.scopes()).containsExactly("agent.draft", "agent.read");
        assertThat(stored.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        verify(audit).created(stored, NOW);
    }

    @Test
    void twoCreatedSecretsDiffer() {
        assertThat(service.create(USER, valid()).token()).isNotEqualTo(service.create(USER, valid()).token());
    }

    @Test
    void createWithAWrongPasswordStoresNothingAndSpendsTheManageBudget() {
        when(credentials.verifyPasswordOf(USER, PASSWORD)).thenReturn(false);

        assertThatThrownBy(() -> service.create(USER, valid())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getType().toString()).endsWith("/invalid-password"));

        verify(totpThrottle).check(USER, TotpThrottle.Bucket.MANAGE);
        verify(repository, never()).save(any());
        verify(totp, never()).verifySecondFactor(any(), any());
    }

    @Test
    void createWithTotpEnrolledAndNoCodeIsAValidationErrorBeforeAnyBudgetIsSpent() {
        when(totp.isActive(USER)).thenReturn(true);

        assertThatThrownBy(() -> service.create(USER, valid())).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(400);
            assertThat(e.getErrors().get(0)).containsEntry("field", "code");
        });

        verifyNoInteractions(totpThrottle);
        verify(repository, never()).save(any());
    }

    @Test
    void createWithTotpEnrolledChecksThePasswordThenConsumesTheCodeLast() {
        when(totp.isActive(USER)).thenReturn(true);

        service.create(USER, request(List.of("agent.read"), null, "123456"));

        InOrder order = inOrder(credentials, totp, repository);
        order.verify(credentials).verifyPasswordOf(USER, PASSWORD);
        order.verify(totp).verifySecondFactor(USER, "123456");
        order.verify(repository).save(any(AgentPersonalAccessToken.class));
        verify(totpThrottle).clear(USER, TotpThrottle.Bucket.MANAGE);
    }

    @Test
    void createWithAWrongCodeStoresNothing() {
        when(totp.isActive(USER)).thenReturn(true);
        doThrow(ApiException.invalidCode()).when(totp).verifySecondFactor(USER, "000000");

        assertThatThrownBy(() -> service.create(USER, request(List.of("agent.read"), null, "000000")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType().toString()).endsWith("/invalid-code"));

        verify(repository, never()).save(any());
        verify(totpThrottle, never()).clear(any(), any());
    }

    @Test
    void createWithoutTotpAcceptsThePasswordAloneAndIgnoresACode() {
        service.create(USER, request(List.of("agent.read"), null, "123456"));

        verify(totp, never()).verifySecondFactor(any(), any());
        verify(repository).save(any(AgentPersonalAccessToken.class));
    }

    @Test
    void createIsRejectedWhenTheAccountHasNoOrganization() {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                false, null));

        assertIneligible();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "GESTOR", "STUDENT"})
    void createIsRejectedForAnyRoleOtherThanProfessor(Role role) {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(role), AccountStatus.ACTIVE, false, false, ORG));

        assertIneligible();
    }

    @Test
    void createIsRejectedForMoreThanOneRole() {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR, Role.ADMIN),
                AccountStatus.ACTIVE, false, false, ORG));

        assertIneligible();
    }

    @ParameterizedTest
    @EnumSource(value = AccountStatus.class, names = {"PENDING_EMAIL", "PENDING_COURSE", "SUSPENDED", "DEACTIVATED"})
    void createIsRejectedForAnAccountThatIsNotActive(AccountStatus status) {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), status, false, false, ORG));

        assertIneligible();
    }

    @Test
    void createIsRejectedWhilePasswordChangeOrOnboardingIsPending() {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, true,
                false, ORG));
        assertIneligible();
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                true, ORG));
        assertIneligible();
    }

    @Test
    void createIsRejectedWhenTheOrganizationIsSuspended() {
        when(credentials.isOrganizationActive(ORG)).thenReturn(false);

        assertIneligible();
    }

    private void assertIneligible() {
        assertThatThrownBy(() -> service.create(USER, valid())).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(403);
            assertThat(e.getType().toString()).endsWith("/agent-account-ineligible");
        });
        verify(repository, never()).save(any());
        verify(totp, never()).verifySecondFactor(any(), any());
    }

    @Test
    void createRejectsAScopeOutsideTheAgentCatalogue() {
        assertThatThrownBy(() -> service.create(USER, request(List.of("agent.read", "users.profile.read"), null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
        verify(repository, never()).save(any());
    }

    @Test
    void createRejectsTheRubricWriteScopeWhileItIsSwitchedOff() {
        assertThatThrownBy(() -> service.create(USER, request(List.of("agent.rubric.write"), null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
        verify(repository, never()).save(any());
    }

    @Test
    void createAcceptsTheRubricWriteScopeOnceItIsSwitchedOn() {
        AgentTokenCreateResponse response = newService(true)
                .create(USER, request(List.of("agent.rubric.write", "agent.read"), null, null));

        assertThat(response.scopes()).containsExactly("agent.read", "agent.rubric.write");
    }

    @Test
    void createRejectsAnEmptyScopeList() {
        assertThatThrownBy(() -> service.create(USER, request(List.of(), null, null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void createRejectsALifetimeOutsideOneToNinetyDays() {
        assertThatThrownBy(() -> service.create(USER, request(List.of("agent.read"), 0, null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(USER, request(List.of("agent.read"), 91, null)))
                .isInstanceOf(ApiException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void createRejectsANameWithHtml() {
        assertThatThrownBy(() -> service.create(USER,
                new AgentTokenCreateRequest("<b>x</b>", "claude-code", List.of("agent.read"), null, PASSWORD, null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void createStopsAtFiveActiveTokens() {
        when(repository.countActive(USER, NOW)).thenReturn(5L);

        assertThatThrownBy(() -> service.create(USER, valid())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(409));
        verify(totp, never()).verifySecondFactor(any(), any());
        verify(repository, never()).save(any());
    }

    // ---- listing ----

    @Test
    void listDerivesTheStatusAndNeverExposesTheSecretOrTheHash() {
        AgentPersonalAccessToken active = storedToken("tpi_agent_" + "A".repeat(43), NOW.plusSeconds(60));
        AgentPersonalAccessToken expired = storedToken("tpi_agent_" + "B".repeat(43), NOW.minusSeconds(1));
        AgentPersonalAccessToken revoked = storedToken("tpi_agent_" + "C".repeat(43), NOW.plusSeconds(60));
        revoked.revoke(NOW, USER, AgentTokenRevoker.Reason.USER);
        when(repository.findByOrganizationIdAndProfessorIdOrderByCreatedAtDesc(ORG, USER))
                .thenReturn(List.of(active, expired, revoked));

        List<AgentTokenSummaryResponse> rows = service.list(USER);

        assertThat(rows).extracting(AgentTokenSummaryResponse::status).containsExactly(
                AgentPersonalAccessToken.Status.ACTIVE, AgentPersonalAccessToken.Status.EXPIRED,
                AgentPersonalAccessToken.Status.REVOKED);
        assertThat(rows.get(0).tokenHint()).isEqualTo("AAAA");
        assertThat(rows.toString()).doesNotContain(active.getTokenHash());
    }

    @Test
    void listForAnAccountWithoutOrganizationIsRefused() {
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                false, null));

        assertThatThrownBy(() -> service.list(USER)).isInstanceOf(ApiException.class);
    }

    // ---- revocation ----

    @Test
    void revokeCommitsTheRowBeforeDeletingTheMarker() {
        AgentPersonalAccessToken token = storedToken("tpi_agent_" + "D".repeat(43), NOW.plusSeconds(60));
        when(repository.findById(token.getId())).thenReturn(Optional.of(token));

        service.revoke(USER, token.getId());

        assertThat(token.getRevokedAt()).isEqualTo(NOW);
        assertThat(token.getRevokedBy()).isEqualTo(USER);
        assertThat(token.getRevokeReason()).isEqualTo("USER");
        InOrder order = inOrder(repository, revocations);
        order.verify(repository).save(token);
        order.verify(revocations).revoke(token.getId());
        verify(audit).revoked(token, USER, AgentTokenRevoker.Reason.USER, NOW);
    }

    @Test
    void revokeOfSomeoneElsesOrUnknownTokenIsNotFound() {
        AgentPersonalAccessToken foreign = AgentPersonalAccessToken.create(UUID.randomUUID(), ORG, "claude-code", "x",
                "h".repeat(43), "abcd", new TreeSet<>(Set.of("agent.read")), NOW, NOW.plusSeconds(60));
        when(repository.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.revoke(USER, foreign.getId())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.revoke(USER, UUID.randomUUID())).isInstanceOf(ApiException.class);
        assertThat(foreign.getRevokedAt()).isNull();
        verify(revocations, never()).revoke(any());
    }

    @Test
    void revokeIsIdempotentAndKeepsTheFirstRevocation() {
        AgentPersonalAccessToken token = storedToken("tpi_agent_" + "E".repeat(43), NOW.plusSeconds(60));
        token.revoke(NOW.minusSeconds(100), null, AgentTokenRevoker.Reason.PASSWORD_CHANGED);
        when(repository.findById(token.getId())).thenReturn(Optional.of(token));

        service.revoke(USER, token.getId());

        assertThat(token.getRevokedAt()).isEqualTo(NOW.minusSeconds(100));
        assertThat(token.getRevokeReason()).isEqualTo("PASSWORD_CHANGED");
        verify(revocations).revoke(token.getId());
    }

    @Test
    void revokeWhileRedisIsDownAnswers503ButTheRowStaysRevoked() {
        AgentPersonalAccessToken token = storedToken("tpi_agent_" + "F".repeat(43), NOW.plusSeconds(60));
        when(repository.findById(token.getId())).thenReturn(Optional.of(token));
        doThrow(new IllegalStateException("redis down")).when(revocations).revoke(token.getId());

        assertThatThrownBy(() -> service.revoke(USER, token.getId())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(503));

        assertThat(token.getRevokedAt()).isEqualTo(NOW);
    }

    @Test
    void systemRevocationMarksEveryLiveTokenAndDropsTheMarkers() {
        AgentPersonalAccessToken first = storedToken("tpi_agent_" + "G".repeat(43), NOW.plusSeconds(60));
        AgentPersonalAccessToken second = storedToken("tpi_agent_" + "H".repeat(43), NOW.plusSeconds(60));
        when(repository.findUnrevokedByProfessor(USER)).thenReturn(List.of(first, second));

        service.revokeAllForUser(USER, AgentTokenRevoker.Reason.PASSWORD_CHANGED);

        assertThat(first.getRevokeReason()).isEqualTo("PASSWORD_CHANGED");
        assertThat(first.getRevokedBy()).isNull();
        assertThat(second.getRevokedAt()).isEqualTo(NOW);
        verify(revocations).revoke(first.getId());
        verify(revocations).revoke(second.getId());
        verify(audit, times(2)).revoked(any(), eq(null), eq(AgentTokenRevoker.Reason.PASSWORD_CHANGED), eq(NOW));
    }

    @Test
    void systemRevocationOfAnOrganizationUsesTheOrganizationQuery() {
        AgentPersonalAccessToken token = storedToken("tpi_agent_" + "I".repeat(43), NOW.plusSeconds(60));
        when(repository.findUnrevokedByOrganization(ORG)).thenReturn(List.of(token));

        service.revokeAllForOrganization(ORG, AgentTokenRevoker.Reason.ORGANIZATION_SUSPENDED);

        assertThat(token.getRevokeReason()).isEqualTo("ORGANIZATION_SUSPENDED");
        verify(revocations).revoke(token.getId());
    }

    @Test
    void aFailingMarkerDeleteDuringSystemRevocationDoesNotUndoTheRevocation() {
        AgentPersonalAccessToken token = storedToken("tpi_agent_" + "J".repeat(43), NOW.plusSeconds(60));
        when(repository.findUnrevokedByProfessor(USER)).thenReturn(List.of(token));
        doThrow(new IllegalStateException("redis down")).when(revocations).revoke(token.getId());

        service.revokeAllForUser(USER, AgentTokenRevoker.Reason.ACCOUNT_DEACTIVATED);

        assertThat(token.getRevokedAt()).isEqualTo(NOW);
    }

    // ---- exchange ----

    private String liveSecret(Instant expiresAt, AgentPersonalAccessToken[] holder) {
        String secret = "tpi_agent_" + "K".repeat(43);
        AgentPersonalAccessToken token = storedToken(secret, expiresAt);
        holder[0] = token;
        when(repository.findByTokenHash(TokenHashing.sha256Base64Url(secret))).thenReturn(Optional.of(token));
        return secret;
    }

    @Test
    void exchangeIssuesAnAgentJwtWithTheClaimsOfTheContract() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plus(Duration.ofDays(10)), holder);

        AgentTokenExchangeResponse response = service.exchange(secret);

        ArgumentCaptor<TokenClaims> claims = ArgumentCaptor.forClass(TokenClaims.class);
        verify(signer).signAgentToken(claims.capture());
        JWTClaimsSet set = claims.getValue().toClaimsSet("users-service", Duration.ZERO);
        assertThat(set.getClaim("type")).isEqualTo("agent");
        assertThat(set.getSubject()).isEqualTo(USER.toString());
        assertThat(set.getClaim("org_id")).isEqualTo(ORG.toString());
        assertThat(set.getClaim("pat_id")).isEqualTo(holder[0].getId().toString());
        assertThat(set.getClaim("client_id")).isEqualTo("claude-code");
        assertThat(set.getClaim("scope")).isEqualTo("agent.draft agent.read");
        assertThat(set.getClaim("roles")).isEqualTo(List.of("PROFESSOR"));
        assertThat(set.getClaim("aud")).isEqualTo("api-gateway");
        assertThat(set.getClaim("est")).isEqualTo("ACTIVE");
        assertThat(set.getClaim("pwd")).isEqualTo(false);
        assertThat(set.getClaim("onb")).isEqualTo(false);
        assertThat(set.getClaim("sid")).isNull();
        assertThat(set.getClaim("on_behalf_of")).isNull();
        assertThat(set.getClaim("support")).isNull();
        assertThat(set.getJWTID()).isEqualTo(response.jti());
        assertThat(set.getIssueTime().toInstant()).isEqualTo(NOW);
        assertThat(set.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(response.accessToken()).isEqualTo("signed.jwt.value");
        assertThat(response.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(response.scope()).isEqualTo("agent.draft agent.read");
        assertThat(response.toString()).doesNotContain("signed.jwt.value");
        verify(audit).exchanged(holder[0], response.jti(), NOW);
        verify(repository).touchLastUsed(eq(holder[0].getId()), eq(NOW), any());
    }

    @Test
    void exchangeWritesTheMarkerBeforeSigningAndCapsTheLifetimeAtTheTokenExpiry() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(90), holder);

        AgentTokenExchangeResponse response = service.exchange(secret);

        assertThat(response.expiresAt()).isEqualTo(NOW.plusSeconds(90));
        InOrder order = inOrder(revocations, signer);
        order.verify(revocations).authorize(holder[0].getId(), NOW.plusSeconds(90).getEpochSecond(), 90L);
        order.verify(signer).signAgentToken(any());
    }

    @Test
    void exchangeCountsTheAttemptAgainstTheHashOfTheSecret() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(90), holder);

        service.exchange(secret);

        verify(throttle).checkExchange(TokenHashing.sha256Base64Url(secret));
    }

    @Test
    void anUnknownSecretIsNotCountedAgainstAnyPerTokenBudget() {
        assertInvalidToken("tpi_agent_" + "Z".repeat(43));

        verifyNoInteractions(throttle);
    }

    @Test
    void exchangeOfARevokedTokenIsRefusedAndNothingIsWritten() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        holder[0].revoke(NOW.minusSeconds(5), USER, AgentTokenRevoker.Reason.USER);

        assertInvalidToken(secret);

        verify(audit).exchangeRejected(eq(holder[0]), eq("revoked"), any());
        verify(revocations, never()).authorize(any(), anyLong(), anyLong());
    }

    @Test
    void exchangeOfAnExpiredTokenIsRefused() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW, holder);

        assertInvalidToken(secret);

        verify(audit).exchangeRejected(eq(holder[0]), eq("expired"), any());
        verify(revocations, never()).authorize(any(), anyLong(), anyLong());
    }

    @Test
    void exchangeOfAMalformedOrUnknownSecretGivesTheSameAnswer() {
        assertInvalidToken("not-a-token");
        assertInvalidToken("tpi_agent_short");
        assertInvalidToken("tpi_agent_" + "Z".repeat(43));
        verifyNoInteractions(signer);
        verify(revocations, never()).authorize(any(), anyLong(), anyLong());
    }

    @Test
    void theAnswerForARevokedTokenIsIdenticalToTheAnswerForAnUnknownOne() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String revoked = liveSecret(NOW.plusSeconds(600), holder);
        holder[0].revoke(NOW.minusSeconds(5), USER, AgentTokenRevoker.Reason.USER);
        ApiException forRevoked = catchApi(revoked);
        ApiException forUnknown = catchApi("tpi_agent_" + "Z".repeat(43));

        assertThat(forRevoked.getStatus()).isEqualTo(forUnknown.getStatus());
        assertThat(forRevoked.getType()).isEqualTo(forUnknown.getType());
        assertThat(forRevoked.getMessage()).isEqualTo(forUnknown.getMessage());
    }

    @Test
    void exchangeWhileRedisIsDownAnswers503AndSignsNothing() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        doThrow(new IllegalStateException("redis down")).when(revocations).authorize(any(), anyLong(), anyLong());

        assertThatThrownBy(() -> service.exchange(secret)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(503);
            assertThat(e.getType().toString()).endsWith("/storage-unavailable");
        });

        verifyNoInteractions(signer);
        verify(audit, never()).exchanged(any(), any(), any());
    }

    @Test
    void aRevocationThatLandsBetweenTheCheckAndTheMarkerTakesTheMarkerBackAndSignsNothing() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(repository.isRevoked(holder[0].getId())).thenReturn(true);

        assertInvalidToken(secret);

        InOrder order = inOrder(revocations);
        order.verify(revocations).authorize(eq(holder[0].getId()), anyLong(), anyLong());
        order.verify(revocations).revoke(holder[0].getId());
        verifyNoInteractions(signer);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "GESTOR", "STUDENT"})
    void exchangeIsRefusedWhenTheOwnerNowHoldsAnotherRole(Role role) {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(role), AccountStatus.ACTIVE, false, false, ORG));

        assertInvalidToken(secret);

        verifyNoInteractions(signer);
    }

    @ParameterizedTest
    @EnumSource(value = AccountStatus.class, names = {"PENDING_EMAIL", "PENDING_COURSE", "SUSPENDED", "DEACTIVATED"})
    void exchangeIsRefusedWhenTheOwnerIsNoLongerActive(AccountStatus status) {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), status, false, false, ORG));

        assertInvalidToken(secret);

        verifyNoInteractions(signer);
    }

    @Test
    void exchangeIsRefusedWhenPasswordChangeOrOnboardingIsPending() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, true,
                false, ORG));
        assertInvalidToken(secret);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                true, ORG));
        assertInvalidToken(secret);
        verifyNoInteractions(signer);
    }

    @Test
    void exchangeIsRefusedWhenTheOwnerHasNoOrganizationAnymoreOrChangedIt() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                false, null));
        assertInvalidToken(secret);
        when(credentials.tokenData(USER)).thenReturn(account(List.of(Role.PROFESSOR), AccountStatus.ACTIVE, false,
                false, UUID.randomUUID()));
        assertInvalidToken(secret);
        verifyNoInteractions(signer);
    }

    @Test
    void exchangeIsRefusedWhenTheOrganizationIsSuspended() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.isOrganizationActive(ORG)).thenReturn(false);

        assertInvalidToken(secret);

        verifyNoInteractions(signer);
    }

    @Test
    void exchangeIsRefusedWhenTheOwnerWasDeleted() {
        AgentPersonalAccessToken[] holder = new AgentPersonalAccessToken[1];
        String secret = liveSecret(NOW.plusSeconds(600), holder);
        when(credentials.tokenData(USER)).thenThrow(ApiException.invalidCredentials());

        assertInvalidToken(secret);

        verifyNoInteractions(signer);
    }

    private void assertInvalidToken(String secret) {
        ApiException error = catchApi(secret);
        assertThat(error.getStatus().value()).isEqualTo(401);
        assertThat(error.getType().toString()).endsWith("/agent-token-invalid");
    }

    private ApiException catchApi(String secret) {
        try {
            service.exchange(secret);
        } catch (ApiException expected) {
            return expected;
        }
        throw new AssertionError("expected an ApiException");
    }
}

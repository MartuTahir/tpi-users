package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisEphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupportAccessSessionIssuerTest {

    @Test
    void support_token_and_redis_session_share_the_scoped_identity_and_lifetime() throws Exception {
        TokenStore store = mock(TokenStore.class);
        TokenService tokens = mock(TokenService.class);
        Duration lifetime = Duration.ofMinutes(7);
        when(tokens.signPersonTokenWithin(any(TokenClaims.class), eq(lifetime)))
                .thenAnswer(invocation -> new TokenService.IssuedPersonToken("signed-token", lifetime));
        EphemeralTokenService ephemeral = new RedisEphemeralTokenService(
                mock(StringRedisTemplate.class), store, mock(SecondFactorProvider.class),
                mock(OtpService.class), tokens);
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        ClientContext context = new ClientContext("192.0.2.15", "support-browser");

        String token = ephemeral.issueSupportSession(new EphemeralTokenService.SupportSessionRequest(
                userId, List.of(Role.ADMIN), AccountStatus.ACTIVE, true, false, organizationId,
                sessionId, lifetime, context, 0L));

        assertThat(token).isEqualTo("signed-token");
        ArgumentCaptor<TokenClaims> claims = ArgumentCaptor.forClass(TokenClaims.class);
        verify(tokens).signPersonTokenWithin(claims.capture(), eq(lifetime));
        JWTClaimsSet jwt = claims.getValue().toClaimsSet("users-test", lifetime);
        assertThat(jwt.getBooleanClaim("support")).isTrue();
        assertThat(jwt.getStringClaim("org_id")).isEqualTo(organizationId.toString());
        assertThat(jwt.getStringClaim("sid")).isEqualTo(sessionId.toString());

        ArgumentCaptor<TokenStore.SessionData> savedSession = ArgumentCaptor.forClass(TokenStore.SessionData.class);
        verify(store).saveSession(eq(userId), savedSession.capture(), eq(lifetime));
        assertThat(savedSession.getValue().sid()).isEqualTo(sessionId.toString());
        assertThat(savedSession.getValue().userAgent()).isEqualTo("support-browser");
        assertThat(savedSession.getValue().ipAddress()).isEqualTo("192.0.2.15");
    }

    @Test
    void lifetime_and_single_session_deletion_stay_inside_the_auth_boundary() {
        TokenStore store = mock(TokenStore.class);
        TokenService tokens = mock(TokenService.class);
        Duration effectiveLifetime = Duration.ofMinutes(10);
        when(tokens.supportSessionLifetime(Duration.ofHours(2))).thenReturn(effectiveLifetime);
        EphemeralTokenService ephemeral = new RedisEphemeralTokenService(
                mock(StringRedisTemplate.class), store, mock(SecondFactorProvider.class),
                mock(OtpService.class), tokens);
        UUID userId = UUID.randomUUID();
        String sessionId = UUID.randomUUID().toString();

        assertThat(ephemeral.supportSessionLifetime(Duration.ofHours(2))).isEqualTo(effectiveLifetime);
        ephemeral.deleteSession(userId, sessionId);

        verify(store).deleteSession(userId, sessionId);
    }
}

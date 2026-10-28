package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisEphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisEphemeralTokenServiceTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final TokenStore tokens = mock(TokenStore.class);
    private final SecondFactorProvider secondFactor = mock(SecondFactorProvider.class);
    private final OtpService otp = mock(OtpService.class);
    private final TokenService tokenService = mock(TokenService.class);
    private final RedisEphemeralTokenService ephemeral = new RedisEphemeralTokenService(
            redis, tokens, secondFactor, otp, tokenService);

    @Test
    void deleting_all_sessions_revokes_every_active_refresh_family() {
        UUID userId = UUID.randomUUID();
        when(tokens.findSessions(userId)).thenReturn(List.of(
                session("first", "family-a"), session("second", "family-a"), session("third", "family-b"),
                session("support", null)));

        ephemeral.deleteSession(userId);

        verify(tokens).revokeFamily("family-a");
        verify(tokens).revokeFamily("family-b");
        verify(tokens, never()).revokeFamily(null);
        verify(tokens).deleteSession(userId);
    }

    private TokenStore.SessionData session(String sid, String familyId) {
        Instant now = Instant.now();
        return new TokenStore.SessionData(sid, familyId, null, null, null, null, now, now);
    }
}

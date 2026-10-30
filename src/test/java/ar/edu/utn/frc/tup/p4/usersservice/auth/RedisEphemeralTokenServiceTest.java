package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisEphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RedisEphemeralTokenServiceTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final TokenStore tokens = mock(TokenStore.class);
    private final SecondFactorProvider secondFactor = mock(SecondFactorProvider.class);
    private final OtpService otp = mock(OtpService.class);
    private final TokenService tokenService = mock(TokenService.class);
    private final RedisEphemeralTokenService ephemeral = new RedisEphemeralTokenService(
            redis, tokens, secondFactor, otp, tokenService);

    @Test
    void deleting_all_sessions_delegates_to_durable_authority_without_redis_enumeration() {
        UUID userId = UUID.randomUUID();

        ephemeral.deleteSession(userId);

        verify(tokens, never()).findSessions(userId);
        verify(tokens).deleteSession(userId);
    }
}

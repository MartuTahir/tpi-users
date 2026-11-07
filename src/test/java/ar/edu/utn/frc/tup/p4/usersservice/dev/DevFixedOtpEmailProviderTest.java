package ar.edu.utn.frc.tup.p4.usersservice.dev;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DevFixedOtpEmailProviderTest {

    private final OtpService otp = mock(OtpService.class);
    private final OtpProperties props = new OtpProperties(
            Duration.ofMinutes(30), Duration.ofMinutes(5), 5);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final UUID userId = UUID.randomUUID();

    private DevFixedOtpConfig.DevFixedOtpEmailProvider provider(String email) {
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(redis.opsForValue()).thenReturn(valueOps);
        return new DevFixedOtpConfig.DevFixedOtpEmailProvider(otp, props, mails, redis,
                new TransactionTemplate(txManager), "555555", Set.of(email));
    }

    @Test
    void sendsTheFixedCodeToASeededEmail() {
        DevFixedOtpConfig.DevFixedOtpEmailProvider provider = provider("profesor@test.local");

        provider.generateChallenge(userId, "profesor@test.local", "Profesor");

        verify(mails).send(eq(EmailType.TWO_FACTOR_CODE), eq(userId), eq("profesor@test.local"),
                eq(Map.of("firstNames", "Profesor", "code", "555555")));
        verify(valueOps).set("2fa:" + userId, "555555", props.twoFactorTtl());
        verifyNoInteractions(otp);
    }

    @Test
    void delegatesAnyOtherEmailToTheOriginalProvider() {
        DevFixedOtpConfig.DevFixedOtpEmailProvider provider = provider("profesor@test.local");
        when(otp.generate("2fa:" + userId, props.twoFactorTtl())).thenReturn("123456");

        provider.generateChallenge(userId, "otro@test.local", "Otro");

        verify(otp).generate("2fa:" + userId, props.twoFactorTtl());
        verify(mails).send(eq(EmailType.TWO_FACTOR_CODE), eq(userId), eq("otro@test.local"),
                eq(Map.of("firstNames", "Otro", "code", "123456")));
        verifyNoInteractions(valueOps);
    }
}

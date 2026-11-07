package ar.edu.utn.frc.tup.p4.usersservice.dev;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmailOtpProvider;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DevFixedOtpConfigTest {

    private final OtpService otp = mock(OtpService.class);
    private final OtpProperties props = new OtpProperties(
            Duration.ofMinutes(30), Duration.ofMinutes(5), 5);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DevFixedOtpConfig.class)
            .withBean(OtpService.class, () -> otp)
            .withBean(OtpProperties.class, () -> props)
            .withBean(NotificationEventPublisher.class, () -> mails)
            .withBean(StringRedisTemplate.class, () -> redis)
            .withBean(TransactionTemplate.class, () -> tx)
            .withBean(EmailOtpProvider.class, () -> new EmailOtpProvider(otp, props, mails));

    @Test
    void wrapsTheEmailProviderWhenEnabled() {
        runner.withPropertyValues(
                        "spring.profiles.active=dev",
                        "users.dev.fixed-otp.code=555555",
                        "users.dev.seed.professor-email=profesor@test.local",
                        "users.dev.seed.student-email=estudiante@test.local")
                .run(context -> assertThat(context.getBean(EmailOtpProvider.class))
                        .isInstanceOf(DevFixedOtpConfig.DevFixedOtpEmailProvider.class));
    }

    @Test
    void leavesTheEmailProviderAloneWhenDisabled() {
        runner.run(context -> assertThat(context.getBean(EmailOtpProvider.class))
                .isNotInstanceOf(DevFixedOtpConfig.DevFixedOtpEmailProvider.class));
    }
}

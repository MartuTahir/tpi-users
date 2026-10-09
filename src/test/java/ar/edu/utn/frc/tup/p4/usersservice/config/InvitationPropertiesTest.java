package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A wrong-code counter that dies before the longest link would reset the
 * budget while a token is still redeemable, so the pair of TTLs is validated
 * at startup and not left to the deployment to get right by luck.
 */
class InvitationPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("users.invitations.rate.register-max=10")
            .withUserConfiguration(EnableInvitationProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(InvitationProperties.class)
    static class EnableInvitationProperties { }

    @Test
    void anAttemptsTtlShorterThanTheMaxLinkTtlFailsStartup() {
        runner.withPropertyValues(
                        "users.invitations.max-link-ttl=P30D",
                        "users.invitations.attempts-ttl=P7D")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining("users.invitations.attempts-ttl")
                        .hasMessageContaining("users.invitations.max-link-ttl"));
    }

    @Test
    void aCounterOutlivingTheLongestLinkStarts() {
        runner.withPropertyValues(
                        "users.invitations.max-link-ttl=P7D",
                        "users.invitations.attempts-ttl=P30D")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(InvitationProperties.class).attemptsTtl())
                            .isEqualTo(Duration.ofDays(30));
                });
    }

    @Test
    void theDefaultsStartAndShareTheThirtyDayTtl() {
        runner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            InvitationProperties properties = context.getBean(InvitationProperties.class);
            assertThat(properties.maxLinkTtl()).isEqualTo(Duration.ofDays(30));
            assertThat(properties.attemptsTtl()).isEqualTo(Duration.ofDays(30));
            assertThat(properties.maxEntriesPerEvent()).isEqualTo(500);
            assertThat(properties.rate().verifyOtpMax()).isEqualTo(10);
            assertThat(properties.rate().verifyOtpWindow()).isEqualTo(Duration.ofMinutes(15));
        });
    }

    @Test
    void aNonPositiveEntriesCeilingFailsStartup() {
        runner.withPropertyValues("users.invitations.max-entries-per-event=0")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining("users.invitations.max-entries-per-event"));
    }
}

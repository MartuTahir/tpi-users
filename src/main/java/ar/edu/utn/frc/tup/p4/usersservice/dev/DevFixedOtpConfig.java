package ar.edu.utn.frc.tup.p4.usersservice.dev;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmailOtpProvider;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Test-only fixed second factor: the two seeded accounts always receive
 * {@code 555555}, every other account keeps a random code.
 *
 * <p>Active only with the {@code dev} Spring profile. Delete this package,
 * the {@code USERS_DEV_*} block in
 * {@code tpi-system-compose/config/users-service.env} and the
 * {@code USERS_SPRING_PROFILES_ACTIVE=dev} line in the local {@code .env} to
 * remove it. No production class references it.
 */
@Configuration(proxyBeanMethods = false)
@Profile("dev")
@SuppressWarnings("PMD.CommentSize")
public class DevFixedOtpConfig {

    /** Code sent to the seeded accounts when no explicit value is configured. */
    private static final String DEFAULT_CODE = "555555";

    /**
     * Installs the wrapper that gives the seeded accounts a fixed code.
     *
     * @param environment environment used to read the seeded e-mail addresses
     * @param otp lazy OTP service
     * @param props lazy OTP settings
     * @param mails lazy outbox-backed publisher
     * @param redis lazy Redis client
     * @param tx lazy transaction template
     * @return the post-processor that installs the wrapper
     */
    @Bean
    static BeanPostProcessor devFixedOtpPostProcessor(Environment environment,
            ObjectProvider<OtpService> otp,
            ObjectProvider<OtpProperties> props,
            ObjectProvider<NotificationEventPublisher> mails,
            ObjectProvider<StringRedisTemplate> redis,
            ObjectProvider<TransactionTemplate> tx) {
        return new DevFixedOtpPostProcessor(environment, otp, props, mails, redis, tx);
    }

    /**
     * Replaces the e-mail OTP provider with the fixed-code wrapper at startup.
     */
    @SuppressWarnings("PMD.CommentSize")
    static final class DevFixedOtpPostProcessor implements BeanPostProcessor {

        /** Environment used to read the test-only settings lazily. */
        private final Environment environment;

        /** Lazy OTP service. */
        private final ObjectProvider<OtpService> otp;

        /** Lazy OTP settings. */
        private final ObjectProvider<OtpProperties> props;

        /** Lazy outbox-backed publisher. */
        private final ObjectProvider<NotificationEventPublisher> mails;

        /** Lazy Redis client. */
        private final ObjectProvider<StringRedisTemplate> redis;

        /** Lazy transaction template. */
        private final ObjectProvider<TransactionTemplate> tx;

        /**
         * Creates the post-processor with lazy collaborators.
         *
         * @param incomingEnvironment environment used to read the settings
         * @param incomingOtp lazy OTP service
         * @param incomingProps lazy OTP settings
         * @param incomingMails lazy outbox-backed publisher
         * @param incomingRedis lazy Redis client
         * @param incomingTx lazy transaction template
         */
        DevFixedOtpPostProcessor(Environment incomingEnvironment,
                ObjectProvider<OtpService> incomingOtp,
                ObjectProvider<OtpProperties> incomingProps,
                ObjectProvider<NotificationEventPublisher> incomingMails,
                ObjectProvider<StringRedisTemplate> incomingRedis,
                ObjectProvider<TransactionTemplate> incomingTx) {
            this.environment = incomingEnvironment;
            this.otp = incomingOtp;
            this.props = incomingProps;
            this.mails = incomingMails;
            this.redis = incomingRedis;
            this.tx = incomingTx;
        }

        /**
         * Wraps the e-mail provider when it is initialized.
         *
         * @param bean the bean being initialized
         * @param beanName the bean name
         * @return the wrapper for the e-mail provider, or the original bean
         */
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (bean instanceof EmailOtpProvider && !(bean instanceof DevFixedOtpEmailProvider)) {
                String professor = environment.getProperty("users.dev.seed.professor-email", "");
                String student = environment.getProperty("users.dev.seed.student-email", "");
                Set<String> emails = Stream.of(professor, student)
                        .map(String::trim)
                        .filter(value -> !value.isBlank())
                        .map(value -> value.toLowerCase(Locale.ROOT))
                        .collect(Collectors.toSet());
                String code = environment.getProperty("users.dev.fixed-otp.code", DEFAULT_CODE);
                return new DevFixedOtpEmailProvider(otp.getObject(), props.getObject(),
                        mails.getObject(), redis.getObject(), tx.getObject(), code, emails);
            }
            return bean;
        }
    }

    /**
     * E-mail provider that returns the fixed code to the seeded accounts.
     */
    @SuppressWarnings("PMD.CommentSize")
    static final class DevFixedOtpEmailProvider extends EmailOtpProvider {

        /** OTP settings, including the challenge TTL. */
        private final OtpProperties props;

        /** Outbox-backed publisher used for the fixed-code e-mail. */
        private final NotificationEventPublisher mails;

        /** Redis client used to store the fixed code. */
        private final StringRedisTemplate redis;

        /** Transaction template for the mandatory outbox write. */
        private final TransactionTemplate tx;

        /** Code sent to the seeded accounts. */
        private final String fixedCode;

        /** Lowercase addresses that receive the fixed code. */
        private final Set<String> fixedCodeEmails;

        /**
         * Creates the wrapper.
         *
         * @param incomingOtp OTP engine
         * @param incomingProps OTP settings
         * @param incomingMails outbox-backed publisher
         * @param redisTemplate Redis client
         * @param transactionTemplate transaction template
         * @param configuredFixedCode code sent to the seeded accounts
         * @param configuredFixedCodeEmails lowercase addresses that receive the fixed code
         */
        DevFixedOtpEmailProvider(OtpService incomingOtp, OtpProperties incomingProps,
                NotificationEventPublisher incomingMails, StringRedisTemplate redisTemplate,
                TransactionTemplate transactionTemplate, String configuredFixedCode,
                Set<String> configuredFixedCodeEmails) {
            super(incomingOtp, incomingProps, incomingMails);
            this.props = incomingProps;
            this.mails = incomingMails;
            this.redis = redisTemplate;
            this.tx = transactionTemplate;
            this.fixedCode = configuredFixedCode == null || configuredFixedCode.isBlank()
                    ? DEFAULT_CODE
                    : configuredFixedCode;
            this.fixedCodeEmails = configuredFixedCodeEmails == null
                    ? Set.of()
                    : Set.copyOf(configuredFixedCodeEmails);
            if (!fixedCode.matches("\\d{6}")) {
                throw new IllegalStateException(
                        "users.dev.fixed-otp.code must be exactly six digits.");
            }
        }

        /**
         * Sends the fixed code to the seeded accounts and delegates the rest.
         *
         * @param userId the user the challenge is for
         * @param email the destination address
         * @param firstNames the user's first names for the e-mail greeting
         */
        @Override
        public void generateChallenge(UUID userId, String email, String firstNames) {
            if (isFixed(email)) {
                tx.executeWithoutResult(status -> mails.send(
                        EmailType.TWO_FACTOR_CODE, userId, email,
                        Map.of("firstNames", firstNames, "code", fixedCode)));
                redis.opsForValue().set(key(userId), fixedCode, props.twoFactorTtl());
                return;
            }
            tx.executeWithoutResult(status -> super.generateChallenge(userId, email, firstNames));
        }

        /**
         * Tells whether the address receives the fixed code.
         *
         * @param email the destination address
         * @return {@code true} when the address is seeded
         */
        private boolean isFixed(String email) {
            return email != null && !email.isBlank()
                    && fixedCodeEmails.contains(email.toLowerCase(Locale.ROOT));
        }

        /**
         * Builds the Redis key used by the e-mail provider.
         *
         * @param userId the user the challenge is for
         * @return the Redis key
         */
        private String key(UUID userId) {
            return "2fa:" + userId;
        }
    }
}

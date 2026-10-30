package ar.edu.utn.frc.tup.p4.authz;

import java.time.Clock;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@AutoConfiguration
@ConditionalOnClass(RestClient.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(AuthzProperties.class)
@EnableAspectJAutoProxy(proxyTargetClass = true)
public class AuthzAutoConfiguration {
    @Bean
    @ConditionalOnClass(MeterRegistry.class)
    @ConditionalOnMissingBean(ServiceTokenProvider.class)
    @ConditionalOnProperty(prefix = "authz.service-token", name = {"url", "client-id", "client-secret"})
    ServiceTokenProvider authzServiceTokenProvider(AuthzProperties properties, ObjectProvider<Clock> clocks,
                                                   ObjectProvider<RestClient.Builder> builders,
                                                   ObjectProvider<MeterRegistry> meters) {
        MeterRegistry registry = meters.getIfAvailable();
        if (registry == null) {
            throw new IllegalStateException("Configure a Micrometer MeterRegistry with authz.service-token properties");
        }
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getConnectTimeout());
        factory.setReadTimeout(properties.getReadTimeout());
        var client = builders.getIfAvailable(RestClient::builder).clone().requestFactory(factory).build();
        return new HttpServiceTokenProvider(client, properties.getServiceToken(),
                clocks.getIfAvailable(Clock::systemUTC), registry);
    }

    @Bean
    @ConditionalOnMissingBean(PermissionSource.class)
    PermissionSource authzPermissionSource(AuthzProperties properties, ObjectProvider<ServiceTokenProvider> tokens,
                                          ObjectProvider<RestClient.Builder> builders, org.springframework.core.io.ResourceLoader resources) {
        if (properties.getUsersBaseUrl() == null || properties.getUsersBaseUrl().isBlank() || tokens.getIfAvailable() == null) {
            if (properties.getMode() != AuthzProperties.Mode.OFF) {
                throw new IllegalStateException("Supply PermissionSource or authz.users-base-url and ServiceTokenProvider");
            }
            return userId -> { throw new UsersUnavailableException(); };
        }
        if (!org.springframework.util.ClassUtils.isPresent(JacksonSupport.MAPPER_CLASS,
                resources.getClassLoader())) {
            throw new IllegalStateException(JacksonSupport.REQUIRED_MESSAGE);
        }
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getConnectTimeout());
        factory.setReadTimeout(properties.getReadTimeout());
        var client = builders.getIfAvailable(RestClient::builder).clone().baseUrl(properties.getUsersBaseUrl()).requestFactory(factory).build();
        return new HttpPermissionSource(client, tokens.getObject(), properties.getHeaders());
    }

    @Bean
    @ConditionalOnMissingBean(PermissionCache.class)
    PermissionCache authzPermissionCache(PermissionSource source, ObjectProvider<Clock> clock, AuthzProperties properties) {
        return new PermissionCache(source, clock.getIfAvailable(Clock::systemUTC), properties.getCache());
    }
    @Bean
    @ConditionalOnMissingBean
    LegacyAuthorization authzLegacyAuthorization() { return LegacyAuthorization.headerRoles(); }
    @Bean
    @ConditionalOnMissingBean
    DecisionLogger authzDecisionLogger() { return new DecisionLogger(); }
    @Bean
    @ConditionalOnMissingBean(SupportGrantPermissionChecker.class)
    @SuppressWarnings("deprecation")
    SupportAccessChecker authzSupportAccessChecker() { return SupportAccessChecker.denyAll(); }
    @Bean
    @ConditionalOnMissingBean
    PermissionEvaluator authzPermissionEvaluator(AuthzProperties properties, PermissionCache cache,
                                                 LegacyAuthorization legacy, DecisionLogger logger) {
        return new PermissionEvaluator(properties, cache, legacy, logger);
    }
    @Bean
    @ConditionalOnMissingBean
    PermissionAdvisor authzPermissionAdvisor(PermissionEvaluator evaluator, AuthzProperties properties) {
        return new PermissionAdvisor(evaluator, properties.getHeaders());
    }
    @Bean
    @ConditionalOnMissingBean
    ResourceOrgGuard authzResourceOrgGuard(AuthzProperties properties, SupportGrantPermissionChecker support, DecisionLogger logger) {
        return new ResourceOrgGuard(properties, support, logger);
    }
    @Bean
    @ConditionalOnMissingBean
    static AnnotationValidator authzAnnotationValidator(org.springframework.beans.factory.ListableBeanFactory beans,
                                                       org.springframework.beans.factory.ObjectProvider<AuthzProperties> properties) {
        return new AnnotationValidator(beans, properties.getIfAvailable(AuthzProperties::new));
    }
    @Bean
    @ConditionalOnMissingBean
    AuthzProblemFactory authzProblemFactory() { return new AuthzProblemFactory(); }
    @Bean
    @ConditionalOnMissingBean
    AuthzErrorResponder authzErrorResponder(AuthzProblemFactory factory) {
        return new ProblemDetailAuthzErrorResponder(factory);
    }
    @Bean
    @ConditionalOnMissingBean
    AuthzExceptionHandler authzExceptionHandler(AuthzErrorResponder errors) { return new AuthzExceptionHandler(errors); }
}

package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import java.util.Set;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class AutoConfigurationTest {
    final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class, AuthzJsonAutoConfiguration.class, AuthzKafkaAutoConfiguration.class));

    @AfterEach void cleanup() { RequestContextHolder.resetRequestAttributes(); }

    @Test void defaultsOffWithoutHttpCredentialsOrKafka() {
        runner.withClassLoader(new FilteredClassLoader("org.springframework.kafka", "org.apache.kafka")).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(PermissionCache.class).hasSingleBean(ResourceOrgGuard.class)
                    .hasSingleBean(SupportGrantPermissionChecker.class);
            assertThat(context.getBean(AuthzProperties.class).getMode()).isEqualTo(AuthzProperties.Mode.OFF);
            assertThat(context).doesNotHaveBean("authzPermissionEventListener");
        });
    }
    @Test void kafkaDisabledByDefaultEvenWithKafkaOnClasspath() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("authzPermissionEventListener"));
    }
    @Test void kafkaEnabledWithoutKafkaClasspathIsSafe() {
        runner.withPropertyValues("authz.kafka.enabled=true")
                .withClassLoader(new FilteredClassLoader("org.springframework.kafka", "org.apache.kafka"))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("authzPermissionEventListener"));
    }
    @Test void activeModeFailsStartupWithoutSource() {
        runner.withPropertyValues("authz.mode=on").run(context -> assertThat(context).hasFailed());
    }
    @Test void sharedServiceTokenProviderIsCreatedOnlyWhenConfigured() {
        runner.withPropertyValues("authz.service-token.url=http://gateway.test/api/users/public/auth/token",
                        "authz.service-token.client-id=course-service", "authz.service-token.client-secret=secret",
                        "authz.service-token.cache-max-entries=42")
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(HttpServiceTokenProvider.class)
                            .hasSingleBean(ServiceTokenProvider.class);
                    assertThat(context.getBean(AuthzProperties.class).getServiceToken().getCacheMaxEntries()).isEqualTo(42);
                });
    }
    @Test void hostServiceTokenProviderTakesPrecedenceOverTheSharedDefault() {
        ServiceTokenProvider host = (audience, scopes, onBehalfOf, organizationId) -> "host-token";
        runner.withPropertyValues("authz.service-token.url=http://gateway.test/api/users/public/auth/token",
                        "authz.service-token.client-id=course-service", "authz.service-token.client-secret=secret")
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withBean(ServiceTokenProvider.class, () -> host)
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(HttpServiceTokenProvider.class);
                    assertThat(context.getBean(ServiceTokenProvider.class)).isSameAs(host);
                });
    }
    @Test void httpSourceAndPropertiesAreConfigured() {
        runner.withPropertyValues("authz.mode=on", "authz.users-base-url=http://users.test", "authz.cache.ttl=30s",
                        "authz.cache.stale-grace=2m", "authz.headers.user-id=X-Actor")
                .withBean(ServiceTokenProvider.class,
                        () -> (audience, scopes, onBehalfOf, organizationId) -> "test-service-token")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(HttpPermissionSource.class);
                    var props = context.getBean(AuthzProperties.class);
                    assertThat(props.getCache().getTtl()).isEqualTo(java.time.Duration.ofSeconds(30));
                    assertThat(props.getCache().getStaleGrace()).isEqualTo(java.time.Duration.ofMinutes(2));
                    assertThat(props.getHeaders().getUserId()).isEqualTo("X-Actor");
                });
    }
    @Test void localSourceWinsAndPublicServiceAndClassAnnotationsAreProxied() {
        runner.withPropertyValues("authz.mode=on").withUserConfiguration(LocalConfig.class).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(PermissionSource.class);
            assertThat(context.getBean(PermissionSource.class)).isNotInstanceOf(HttpPermissionSource.class);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
            var service = context.getBean(SampleService.class);
            assertThat(AopUtils.isAopProxy(service)).isTrue();
            assertThat(service.read()).isEqualTo("read");
            assertThatThrownBy(service::write).isInstanceOf(PermissionDeniedException.class);
            assertThat(context.getBean(ClassSecuredService.class).read()).isEqualTo("class-read");
        });
    }
    @Test void invalidDurationsFailBinding() {
        runner.withPropertyValues("authz.cache.ttl=0s").run(context -> assertThat(context).hasFailed());
    }

    @Test void localAuthorizationWorksWithoutJacksonAndWithKafkaDisabled() {
        runner.withClassLoader(new FilteredClassLoader(JacksonSupport.PACKAGE))
                .withPropertyValues("authz.mode=on", "authz.kafka.enabled=false")
                .withUserConfiguration(LocalConfig.class).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PermissionCache.class)
                            .hasSingleBean(ResourceOrgGuard.class).doesNotHaveBean("authzPermissionInvalidator")
                            .doesNotHaveBean("authzPermissionEventListener");
                    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
                    assertThat(context.getBean(SampleService.class).read()).isEqualTo("read");
                    assertThatThrownBy(context.getBean(SampleService.class)::write).isInstanceOf(PermissionDeniedException.class);
                    context.getBean(ResourceOrgGuard.class).require(ORG);
                });
    }

    @Test void configuredHttpSourceRequiresJacksonExplicitly() {
        runner.withClassLoader(new FilteredClassLoader(JacksonSupport.PACKAGE))
                .withPropertyValues("authz.mode=on", "authz.users-base-url=http://users.test")
                .withBean(ServiceTokenProvider.class,
                        () -> (audience, scopes, onBehalfOf, organizationId) -> "test-service-token")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage(JacksonSupport.REQUIRED_MESSAGE);
                });
    }

    @Test void enableAutoConfigurationDiscoversStarterFromImports() {
        new WebApplicationContextRunner().withUserConfiguration(DiscoveredHost.class)
                .withPropertyValues("authz.mode=on", "authz.kafka.enabled=false").run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PermissionCache.class)
                            .hasSingleBean(PermissionEvaluator.class).hasSingleBean(ResourceOrgGuard.class)
                            .hasSingleBean(PermissionInvalidator.class).hasSingleBean(AuthzExceptionHandler.class)
                            .hasSingleBean(AuthzErrorResponder.class);
                    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
                    var service = context.getBean(SampleService.class);
                    assertThat(AopUtils.isAopProxy(service)).isTrue();
                    assertThat(service.read()).isEqualTo("read");
                });
    }

    @Test void hostErrorResponderReplacesTheDefaultBean() {
        var hostResponder = new AuthzErrorResponder() {
            @Override public ResponseEntity<?> notFound() { return ResponseEntity.status(HttpStatus.NOT_FOUND).build(); }
            @Override public ResponseEntity<?> denied() { return ResponseEntity.status(HttpStatus.FORBIDDEN).build(); }
        };
        runner.withBean(AuthzErrorResponder.class, () -> hostResponder).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AuthzErrorResponder.class);
            assertThat(context.getBean(AuthzErrorResponder.class)).isSameAs(hostResponder);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class DiscoveredHost {
        @Bean PermissionSource source() { return TestFixtures::snapshot; }
        @Bean SampleService service() { return new SampleService(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class LocalConfig {
        @Bean PermissionSource localSource() { return user -> new PermissionSnapshot(user, ORG, 17, Set.of(PERMISSION)); }
        @Bean SampleService sampleService() { return new SampleService(); }
        @Bean ClassSecuredService classSecuredService() { return new ClassSecuredService(); }
    }
    public static class SampleService {
        @RequirePermission("course.cohort.read") public String read() { return "read"; }
        @RequirePermission("course.cohort.write") public String write() { return "write"; }
    }
    @RequirePermission("course.cohort.read")
    public static class ClassSecuredService { public String read() { return "class-read"; } }
}

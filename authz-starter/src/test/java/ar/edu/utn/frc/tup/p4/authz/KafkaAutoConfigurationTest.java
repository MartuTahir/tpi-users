package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

class KafkaAutoConfigurationTest {
    final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class, AuthzJsonAutoConfiguration.class, AuthzKafkaAutoConfiguration.class))
            .withUserConfiguration(KafkaConfig.class)
            .withPropertyValues("authz.kafka.enabled=true", "authz.kafka.auto-startup=false");

    @Test void enabledListenerRegistersWithoutConnectingToBroker() {
        runner.withPropertyValues("authz.kafka.group-id=course-instance-123").run(context -> {
            assertThat(context).hasNotFailed().hasBean("authzPermissionEventListener");
            var registry = context.getBean(KafkaListenerEndpointRegistry.class);
            assertThat(registry.getListenerContainers()).hasSize(1);
            var container = registry.getListenerContainers().iterator().next();
            assertThat(container.isRunning()).isFalse();
            assertThat(container.getContainerProperties().getGroupId()).isEqualTo("course-instance-123");
            assertThat(container.getContainerProperties().getTopics()).containsExactly("users.events");
        });
    }
    @Test void listenerRestoresCorrelationAndNeverLogsRawPayload() {
        var cache = new PermissionCache(TestFixtures::snapshot, new TestFixtures.MutableClock(), new AuthzProperties.Cache());
        var invalidator = new PermissionInvalidator(cache);
        var listener = new AuthzKafkaAutoConfiguration.PermissionEventListener(invalidator, new AuthzProperties.Headers());
        var record = new org.apache.kafka.clients.consumer.ConsumerRecord<String, String>("users.events", 0, 1, "key", "private malformed payload");
        record.headers().add("traceparent", TestFixtures.PARENT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        record.headers().add("X-Request-Id", "request-abc_123".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PermissionInvalidator.class);
        var capture = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>() {
            @Override protected void append(ch.qos.logback.classic.spi.ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        capture.start();
        logger.addAppender(capture);
        org.slf4j.MDC.put("traceId", "previous-trace");
        org.slf4j.MDC.put("requestId", "previous-request");
        try {
            listener.receive(record);
            assertThat(capture.list).hasSize(1);
            var event = capture.list.getFirst();
            assertThat(event.getMessage()).isEqualTo("authz.invalidation.malformed");
            assertThat(event.getMDCPropertyMap()).containsEntry("traceId", TestFixtures.TRACE).containsEntry("requestId", "request-abc_123");
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(org.slf4j.MDC.get("traceId")).isEqualTo("previous-trace");
            assertThat(org.slf4j.MDC.get("requestId")).isEqualTo("previous-request");
        } finally {
            org.slf4j.MDC.clear();
            logger.detachAppender(capture);
            capture.stop();
        }
    }

    @Test void enabledKafkaRequiresExplicitInstanceGroup() {
        runner.run(context -> assertThat(context).hasFailed());
    }
    @Configuration(proxyBeanMethods = false)
    static class KafkaConfig {
        @Bean ConsumerFactory<String, String> consumerFactory() {
            return new DefaultKafkaConsumerFactory<>(Map.of("bootstrap.servers", "unused.invalid:9092"));
        }
    }
}

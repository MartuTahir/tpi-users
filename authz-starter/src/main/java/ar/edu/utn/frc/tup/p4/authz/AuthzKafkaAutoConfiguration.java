package ar.edu.utn.frc.tup.p4.authz;

import java.util.HashMap;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

@AutoConfiguration(after = {AuthzAutoConfiguration.class, AuthzJsonAutoConfiguration.class})
@ConditionalOnClass(KafkaListener.class)
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication(
        type = org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "authz.kafka", name = "enabled", havingValue = "true")
@EnableKafka
public class AuthzKafkaAutoConfiguration {
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> authzKafkaListenerContainerFactory(
            ConsumerFactory<?, ?> hostConsumerFactory, AuthzProperties properties) {
        if (properties.getKafka().getGroupId() == null || properties.getKafka().getGroupId().isBlank()) {
            throw new IllegalArgumentException("authz.kafka.group-id must be unique per application instance");
        }
        var config = new HashMap<String, Object>(hostConsumerFactory.getConfigurationProperties());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setAutoStartup(properties.getKafka().isAutoStartup());
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config));
        return factory;
    }

    @Bean
    PermissionEventListener authzPermissionEventListener(PermissionInvalidator invalidator, AuthzProperties properties) {
        return new PermissionEventListener(invalidator, properties.getHeaders());
    }

    public static final class PermissionEventListener {
        private final PermissionInvalidator invalidator;
        private final AuthzProperties.Headers headers;
        public PermissionEventListener(PermissionInvalidator invalidator, AuthzProperties.Headers headers) {
            this.invalidator = invalidator;
            this.headers = headers;
        }

        @KafkaListener(topics = "${authz.kafka.topic:users.events}", groupId = "${authz.kafka.group-id}",
                containerFactory = "authzKafkaListenerContainerFactory")
        public void receive(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
            String previousTrace = org.slf4j.MDC.get("traceId");
            String previousRequest = org.slf4j.MDC.get("requestId");
            try {
                String parent = AuthzIdentity.validTraceparent(header(record, headers.getTraceparent()));
                put("traceId", parent == null ? null : parent.substring(3, 35));
                String requestId = header(record, headers.getRequestId());
                put("requestId", AuthzIdentity.validRequestId(requestId) ? requestId : null);
                invalidator.acceptEnvelope(record.value());
            } finally {
                put("traceId", previousTrace);
                put("requestId", previousRequest);
            }
        }

        private String header(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record, String name) {
            var header = record.headers().lastHeader(name);
            return header == null || header.value() == null ? null
                    : new String(header.value(), java.nio.charset.StandardCharsets.UTF_8);
        }
        private void put(String key, String value) {
            if (value == null) { org.slf4j.MDC.remove(key); } else { org.slf4j.MDC.put(key, value); }
        }
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;

/**
 * Configures the incoming Kafka boundary described by DEC-34.
 * Messages remain raw JSON strings, while listener startup can be disabled in
 * environments without a broker.
 */
// The only listener is CourseValidationListener and every envelope is read as
// a raw JSON String parsed with Jackson, so the value deserializer is
// StringDeserializer and no type mapping is bound to the container. The
// factory is built here rather than tweaking the auto-configured one so that
// `users.kafka.listener-auto-startup` can gate container startup: the ITs
// have no broker, set it to false and invoke the listener directly.
@Configuration
@EnableKafka
public class KafkaConfig {

    /**
     * Builds the listener factory; overrides must preserve its configuration.
     * @param consumerFactory Boot-configured consumer factory
     * @param autoStartup whether listeners start automatically
     * @return configured listener container factory
     */
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<Object, Object> consumerFactory,
            @Value("${users.kafka.listener-auto-startup:true}") boolean autoStartup) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.setAutoStartup(autoStartup);
        return factory;
    }
}

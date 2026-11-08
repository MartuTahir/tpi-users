package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.MailDeliveryResultPoisonException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Configures the incoming Kafka boundary described by DEC-34.
 * Messages remain raw JSON strings, while listener startup can be disabled in
 * environments without a broker.
 */
// FOUR listeners share this factory: CourseValidationListener (default group,
// `users-service`), CohortInvitationListener (own group,
// `users-service-invitations`), MailDeliveryResultListener (own group,
// `users-service-invitation-delivery`) and GlobalParameterChangeListener (own
// group). Every envelope is read as a raw JSON String
// parsed with Jackson, so the value deserializer is StringDeserializer and no
// type mapping is bound to the container. The factory is built here rather
// than tweaking the auto-configured one so that
// `users.kafka.listener-auto-startup` can gate container startup: the ITs
// have no broker, set it to false and invoke the listener directly.
// Ack mode stays the container default: the listeners do not acknowledge.
@Configuration
@EnableKafka
public class KafkaConfig {

    /** Wait between retries of a failed inbound record. */
    private static final long DEAD_LETTER_RETRY_INTERVAL_MS = 2_000L;

    /** Retries after the first failure, before the record is dead-lettered. */
    private static final long DEAD_LETTER_MAX_RETRIES = 3L;

    /**
     * Retries three times, then publishes the record to {@code {topic}.DLT}.
     * Poison records of every consumed contract are published there without
     * those retries.
     * @param kafka producer used only to publish the dead letter
     * @return error handler shared by every listener of the factory
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafka) {
        // This client defaults to "-dlt". The platform topic is "{source}.DLT".
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafka,
                KafkaConfig::deadLetterDestination);
        DefaultErrorHandler handler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(DEAD_LETTER_RETRY_INTERVAL_MS, DEAD_LETTER_MAX_RETRIES));
        handler.addNotRetryableExceptions(CourseEventPoisonException.class,
                ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException.class,
                MailDeliveryResultPoisonException.class);
        return handler;
    }

    /**
     * Names the dead-letter topic and leaves the partition to the producer.
     * Reusing the source partition would fail on a DLT with fewer partitions
     * and the record would be redelivered forever.
     * @param record the failed record
     * @param exception why it failed
     * @return the {@code {topic}.DLT} destination with no fixed partition
     */
    static TopicPartition deadLetterDestination(ConsumerRecord<?, ?> record, Exception exception) {
        return new TopicPartition(record.topic() + ".DLT", -1);
    }

    /**
     * Builds the listener factory; overrides must preserve its configuration.
     * @param consumerFactory Boot-configured consumer factory
     * @param errorHandler retries, then dead-letters the failed record
     * @param autoStartup whether listeners start automatically
     * @return configured listener container factory
     */
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<Object, Object> consumerFactory,
            DefaultErrorHandler errorHandler,
            @Value("${users.kafka.listener-auto-startup:true}") boolean autoStartup) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.setCommonErrorHandler(errorHandler);
        factory.setAutoStartup(autoStartup);
        return factory;
    }
}

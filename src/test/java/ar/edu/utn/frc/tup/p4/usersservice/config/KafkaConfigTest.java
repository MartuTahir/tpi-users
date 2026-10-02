package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Unit tests for the Kafka listener factory wiring. */
class KafkaConfigTest {

    @Test
    void reusesTheBootConfiguredConsumerFactory() {
        @SuppressWarnings("unchecked")
        ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);

        var listenerFactory = new KafkaConfig()
                .kafkaListenerContainerFactory(
                        consumerFactory,
                        new DefaultErrorHandler(new FixedBackOff(0L, 0L)),
                        false);

        assertThat(listenerFactory.getConsumerFactory()).isSameAs(consumerFactory);
    }
}

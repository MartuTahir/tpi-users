package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.apache.kafka.common.errors.ClusterAuthorizationException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.UnknownTopicIdException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxFailureClassifierTest {

    @Test
    void terminalFailuresAreDetectedDirectlyAndThroughWrappers() {
        assertThat(OutboxFailureClassifier.isTerminal(new SerializationException("bad payload"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(new RecordTooLargeException("payload too large"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(new UnknownTopicOrPartitionException("missing"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(new UnknownTopicIdException("missing"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(new TopicAuthorizationException("produce denied"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(new ClusterAuthorizationException("cluster denied"))).isTrue();
        assertThat(OutboxFailureClassifier.isTerminal(
                new ExecutionException(new TopicAuthorizationException("produce denied")))).isTrue();
    }

    @Test
    void connectivityAndTimeoutFailuresRemainRetryable() {
        assertThat(OutboxFailureClassifier.isTerminal(new IllegalStateException("broker unavailable"))).isFalse();
        assertThat(OutboxFailureClassifier.isTerminal(new NetworkException("connection reset"))).isFalse();
        assertThat(OutboxFailureClassifier.isTerminal(
                new ExecutionException(new org.apache.kafka.common.errors.TimeoutException("no acknowledgement"))))
                .isFalse();
    }
}

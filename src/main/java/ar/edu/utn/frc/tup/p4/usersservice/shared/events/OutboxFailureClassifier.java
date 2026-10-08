package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.UnknownTopicIdException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;

/**
 * Separates Kafka delivery failures that cannot succeed on retry from
 * temporary ones. Only terminal failures park immediately; connectivity
 * and timeout failures keep retrying until the retry window closes.
 */
final class OutboxFailureClassifier {

    private OutboxFailureClassifier() {
    }

    /**
     * Terminal failures need an operator fix (topic, authorization or payload) before
     * the stored record can ever be accepted.
     *
     * @param failure exception observed while waiting for Kafka, possibly wrapped
     * @return true when retrying the unchanged record cannot succeed
     */
    static boolean isTerminal(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SerializationException
                    || cause instanceof RecordTooLargeException
                    || cause instanceof RecordBatchTooLargeException
                    || cause instanceof UnknownTopicOrPartitionException
                    || cause instanceof UnknownTopicIdException
                    || cause instanceof AuthorizationException) {
                return true;
            }
        }
        return false;
    }
}

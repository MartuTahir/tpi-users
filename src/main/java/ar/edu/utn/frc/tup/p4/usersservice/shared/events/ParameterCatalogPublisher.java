package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Declares the parameter catalog of this service on {@code users.events} at
 * every start, through the transactional outbox like any other event. The
 * Kafka key is the owner id, as the Backoffice contract requires.
 */
@Component
public class ParameterCatalogPublisher {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(ParameterCatalogPublisher.class);

    /** Aggregate category of the catalog event. */
    private static final String AGGREGATE = "parameter_catalog";

    /** Writes events to the outbox. */
    private final AccountEventPublisher outbox;

    /** Topic names. */
    private final KafkaTopicsProperties topics;

    /** The outbox write needs a transaction. */
    private final TransactionTemplate tx;

    /**
     * @param accountEventPublisher writes events to the outbox
     * @param kafkaTopicsProperties topic names
     * @param txManager transaction manager of the outbox
     */
    public ParameterCatalogPublisher(AccountEventPublisher accountEventPublisher,
                                     KafkaTopicsProperties kafkaTopicsProperties,
                                     PlatformTransactionManager txManager) {
        this.outbox = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * Publishes the catalog once the application is ready. A failure is
     * logged and never prevents the service from starting.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            publish();
        } catch (RuntimeException exception) {
            LOG.error("PARAMETER_CATALOG_PUBLISH_FAILED owner={} reason={}",
                    ParameterCatalog.OWNER, exception.getClass().getSimpleName());
        }
    }

    /**
     * Writes the current catalog snapshot to the outbox.
     */
    public void publish() {
        tx.executeWithoutResult(status -> outbox.publish(
                topics.usersEvents(),
                ParameterCatalog.OWNER,
                ParameterCatalog.EVENT_TYPE,
                ParameterCatalog.EVENT_VERSION,
                // The catalog describes the platform, not a row of any organization.
                new AccountEventPublisher.EventSource(AGGREGATE,
                        UUID.nameUUIDFromBytes(ParameterCatalog.OWNER.getBytes(
                                StandardCharsets.UTF_8)),
                        null),
                ParameterCatalog.payload()));
        LOG.info("PARAMETER_CATALOG_DECLARED owner={} catalogVersion={} parameters={}",
                ParameterCatalog.OWNER, ParameterCatalog.CATALOG_VERSION, ParameterCatalog.ENTRIES.size());
    }
}

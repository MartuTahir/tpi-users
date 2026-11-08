package ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends privacy events to {@code privacy.events} through the outbox, in the
 * caller's transaction. While {@code users.privacy.events.publish-enabled} is
 * false (the topic is not approved yet) the events wait in
 * {@code privacy_pending_events} as PENDING_PUBLICATION and are released, in
 * order, when it turns on: none is lost.
 */
@Component
public class PrivacyEventPublisher {

    /** Status of an event waiting for the topic. */
    public static final String PENDING_PUBLICATION = "PENDING_PUBLICATION";

    /** Status of an event already handed to the outbox. */
    public static final String RELEASED = "RELEASED";

    /** Aggregate type recorded in the outbox. */
    private static final String AGGREGATE = "privacy";

    /** Version of every privacy payload. */
    private static final int VERSION = 1;

    /** Rows released per run. */
    private static final int BATCH = 100;

    /** Writes the outbox. */
    private final AccountEventPublisher outbox;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Serializes payloads. */
    private final ObjectMapper mapper;

    /** Clock. */
    private final Clock clock;

    /** Whether the topic is approved. */
    private final boolean enabled;

    /** Destination topic. */
    private final String topic;

    /**
     * @param outboxWriter outbox writer
     * @param jdbcTemplate JDBC access
     * @param objectMapper payload serializer
     * @param timeSource   clock
     * @param publishEnabled whether the topic is approved
     * @param topicName    destination topic
     */
    public PrivacyEventPublisher(AccountEventPublisher outboxWriter, JdbcTemplate jdbcTemplate,
                                 ObjectMapper objectMapper, Clock timeSource,
                                 @Value("${users.privacy.events.publish-enabled:false}")
                                 boolean publishEnabled,
                                 @Value("${users.privacy.events.topic:privacy.events}")
                                 String topicName) {
        this.outbox = outboxWriter;
        this.jdbc = jdbcTemplate;
        this.mapper = objectMapper;
        this.clock = timeSource;
        this.enabled = publishEnabled;
        this.topic = topicName;
    }

    /**
     * @param eventType      catalog event name
     * @param key            Kafka key (the person id, or the institution id)
     * @param organizationId organization of the event, null for platform accounts
     * @param payload        ids, codes and counts only
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String eventType, UUID key, UUID organizationId, Object payload) {
        if (enabled) {
            outbox.publish(topic, key.toString(), eventType, VERSION,
                    new AccountEventPublisher.EventSource(AGGREGATE, key, organizationId), payload);
            return;
        }
        try {
            jdbc.update("INSERT INTO privacy_pending_events (id, event_type, message_key, "
                    + "aggregate_id, organization_id, payload, status, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID().toString(), eventType,
                    key.toString(), key.toString(),
                    organizationId == null ? null : organizationId.toString(),
                    mapper.writeValueAsString(payload), PENDING_PUBLICATION,
                    LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize " + eventType, e);
        }
    }

    /**
     * Moves the held events to the outbox, oldest first. Does nothing while the
     * topic is off. Safe with several instances: rows are claimed with SKIP LOCKED.
     *
     * @return how many events were released
     */
    @Transactional
    public int releasePending() {
        if (!enabled) {
            return 0;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, event_type, message_key, "
                + "aggregate_id, organization_id, payload FROM privacy_pending_events "
                + "WHERE status = ? ORDER BY created_at, id LIMIT " + BATCH
                + " FOR UPDATE SKIP LOCKED", PENDING_PUBLICATION);
        for (Map<String, Object> row : rows) {
            release(row);
        }
        return rows.size();
    }

    private void release(Map<String, Object> row) {
        try {
            JsonNode payload = mapper.readTree((String) row.get("payload"));
            Object organization = row.get("organization_id");
            outbox.publish(topic, (String) row.get("message_key"), (String) row.get("event_type"),
                    VERSION, new AccountEventPublisher.EventSource(AGGREGATE,
                            UUID.fromString((String) row.get("aggregate_id")),
                            organization == null ? null : UUID.fromString((String) organization)),
                    payload);
            jdbc.update("UPDATE privacy_pending_events SET status = ?, released_at = ? WHERE id = ?",
                    RELEASED, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC),
                    row.get("id"));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt held privacy event " + row.get("id"), e);
        }
    }
}

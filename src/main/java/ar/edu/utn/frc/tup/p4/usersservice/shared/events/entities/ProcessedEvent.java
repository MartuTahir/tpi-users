package ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** DEC-13 - consumer-side idempotency (the mirror image of OutboxEvent). */
@Entity
@Table(name = "processed_events")
public class ProcessedEvent {

    /** Primary key: id of the Kafka event that was processed. */
    @Id @Column(name = "event_id")
    private String eventId;

    /** Type of the event that was processed, kept for observability. */
    @Column(name = "event_type")   private String eventType;
    /** When this event was marked as processed. */
    @Column(name = "processed_at") private Instant processedAt;

    /** Empty constructor JPA needs to instantiate the entity via reflection. */
    protected ProcessedEvent() {
        // No fields to initialize: JPA populates them directly.
    }

    /**
     * @param id id of the Kafka event being marked as processed
     * @param type type of the event, kept for observability
     */
    public ProcessedEvent(String id, String type) {
        this.eventId = id;
        this.eventType = type;
        this.processedAt = Instant.now();
    }

    /** @return the id of the Kafka event that was processed */
    public String getEventId() {
        return eventId;
    }
}

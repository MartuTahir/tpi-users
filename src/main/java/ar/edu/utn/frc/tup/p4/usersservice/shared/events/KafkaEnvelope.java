package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * Field names and readers of the platform envelope, shared by every listener
 * that consumes an event from another service. The wire is snake_case; each
 * listener still owns the decision of what to do when a field does not match
 * its contract, because only the contract's owner can decide whether that is
 * poison or a foreign record.
 */
public final class KafkaEnvelope {

    /** Envelope field holding the event id. */
    public static final String EVENT_ID = "event_id";

    /** Envelope field holding the event type. */
    public static final String EVENT_TYPE = "event_type";

    /** Envelope field holding the contract version. */
    public static final String EVENT_VERSION = "event_version";

    /** Envelope field holding the producer name. */
    public static final String PRODUCER = "producer";

    /** Envelope field holding the payload object. */
    public static final String PAYLOAD = "payload";

    private KafkaEnvelope() {
    }

    /**
     * @param node a JSON field
     * @return its text, or null when the field is missing or not text
     */
    public static String text(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        return node.textValue();
    }

    /**
     * @param value a field read with {@link #text(JsonNode)}
     * @return the parsed UUID, or null when it is missing or not a UUID
     */
    public static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /**
     * @param root parsed event
     * @param expected version the contract fixes
     * @return whether {@code event_version} is exactly that version
     */
    public static boolean isVersion(JsonNode root, int expected) {
        JsonNode version = root.get(EVENT_VERSION);
        return version != null && version.isIntegralNumber() && version.intValue() == expected;
    }
}

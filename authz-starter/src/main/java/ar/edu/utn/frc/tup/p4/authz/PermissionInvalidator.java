package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Broker-independent invalidation; duplicate messages are harmless. */
public final class PermissionInvalidator {
    private static final Logger LOG = LoggerFactory.getLogger(PermissionInvalidator.class);
    private final PermissionCache cache;
    private final JsonMapper json = JsonMapper.builder().build();

    public PermissionInvalidator(PermissionCache cache) { this.cache = cache; }

    public void acceptEnvelope(String message) {
        try {
            var root = json.readTree(message);
            if (!"PERMISSIONS_CHANGED".equals(root.path("eventType").asString())) { return; }
            apply(root.path("payload"));
        } catch (RuntimeException exception) { malformed(); }
    }

    public void acceptPayload(JsonNode payload) {
        try { apply(payload); }
        catch (RuntimeException exception) { malformed(); }
    }

    private void apply(JsonNode payload) {
        switch (payload.path("scope").asString()) {
            case "user" -> cache.invalidate(UUID.fromString(payload.path("user_id").asString()));
            case "pack", "organization", "all" -> cache.invalidateAll();
            default -> throw new IllegalArgumentException("Unsupported permission invalidation scope");
        }
    }

    private void malformed() {
        // Conservatively drop cached permissions and never pass payload-bearing exceptions to Kafka logging.
        cache.invalidateAll();
        LOG.warn("authz.invalidation.malformed");
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Local delivery using existing outbox claims, retries and parking. */
@Component
public class SessionRevocationDelivery {
    /** Compare-and-delete preserves newer logins during reordered delivery. */
    private static final DefaultRedisScript<Long> CLEANUP = cleanupScript();
    /** Redis client with existing bounded connection/command timeouts. */
    private final StringRedisTemplate redis;
    /** Payload decoder; only a version, account id and epoch are persisted. */
    private final ObjectMapper json;

    /**
     * @param template Redis access
     * @param mapper JSON decoder
     */
    public SessionRevocationDelivery(StringRedisTemplate template, ObjectMapper mapper) {
        this.redis = template;
        this.json = mapper;
    }

    private static DefaultRedisScript<Long> cleanupScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("redis/cleanup-session-epoch.lua"));
        script.setResultType(Long.class);
        return script;
    }

    /**
     * @param payload versioned local intent
     * @throws JsonProcessingException corrupt intent, handled by existing retries
     */
    public void deliver(String payload) throws JsonProcessingException {
        JsonNode event = json.readTree(payload);
        UUID owner = UUID.fromString(event.path("userId").asText());
        long epoch = event.path("epoch").asLong(-1);
        if (event.path("version").asInt() != 1 || epoch < 1) {
            throw new IllegalArgumentException("Unsupported session revocation intent");
        }
        String index = "sessions:" + owner;
        Set<String> members = redis.opsForZSet().range(index, 0, -1);
        if (members == null) {
            return;
        }
        for (String sid : members) {
            Long result = redis.execute(CLEANUP, List.of("session:" + owner + ":" + sid, index),
                    sid, Long.toString(epoch));
            if (result == null) {
                throw new IllegalStateException("Session cleanup was not acknowledged");
            }
        }
    }
}

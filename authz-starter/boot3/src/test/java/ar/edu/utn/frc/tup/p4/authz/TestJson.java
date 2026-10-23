package ar.edu.utn.frc.tup.p4.authz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.UUID;

/** Builds invalidation payloads with the Jackson generation of this build. */
final class TestJson {
    private TestJson() { }

    static JsonNode userScopePayload(UUID userId) {
        try {
            return JsonMapper.builder().build().readTree("{\"scope\":\"user\",\"user_id\":\"" + userId + "\"}");
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

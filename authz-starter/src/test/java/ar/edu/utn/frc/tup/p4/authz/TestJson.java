package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Builds invalidation payloads with the Jackson generation of this build. */
final class TestJson {
    private TestJson() { }

    static JsonNode userScopePayload(UUID userId) {
        return JsonMapper.builder().build().readTree("{\"scope\":\"user\",\"user_id\":\"" + userId + "\"}");
    }
}

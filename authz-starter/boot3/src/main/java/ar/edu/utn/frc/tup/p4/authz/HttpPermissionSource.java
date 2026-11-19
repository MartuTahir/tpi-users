package ar.edu.utn.frc.tup.p4.authz;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.UUID;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

public final class HttpPermissionSource implements PermissionSource {
    private final RestClient client;
    private final ServiceTokenProvider tokens;
    private final AuthzProperties.Headers headers;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public HttpPermissionSource(RestClient client, ServiceTokenProvider tokens, AuthzProperties.Headers headers) {
        this.client = client;
        this.tokens = tokens;
        this.headers = headers;
    }

    @Override
    public PermissionSnapshot load(UUID userId) {
        try {
            var request = client.get().uri("/internal/authz/users/{user_id}/permissions", userId)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION,
                            "Bearer " + tokens.token("users-service", Set.of("users.authz.read"), null, null));
            var identity = AuthzIdentity.current(headers);
            if (identity.traceparent() != null) {
                request.header(headers.getTraceparent(), identity.traceparent());
            }
            if (identity.requestId() != null) {
                request.header(headers.getRequestId(), identity.requestId());
            }
            var body = request.retrieve()
                    .onStatus(status -> status.is4xxClientError(), (outgoing, response) -> {
                        throw new PermissionSourceRejectedException();
                    }).body(JsonNode.class);
            if (body == null || !body.isObject() || !body.path("version").isIntegralNumber()
                    || !body.path("version").canConvertToLong() || body.path("version").longValue() < 0) {
                throw new UsersUnavailableException();
            }
            // A primitive long would otherwise coerce null/missing or fractional versions.
            PermissionSnapshot snapshot;
            try { snapshot = json.treeToValue(body, PermissionSnapshot.class); }
            catch (JsonProcessingException exception) { throw new UsersUnavailableException(); }
            if (snapshot == null || !userId.equals(snapshot.userId())) {
                throw new UsersUnavailableException();
            }
            return snapshot;
        } catch (PermissionSourceRejectedException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            // RestClient exceptions may contain response bodies. Do not retain them.
            throw new UsersUnavailableException();
        }
    }
}

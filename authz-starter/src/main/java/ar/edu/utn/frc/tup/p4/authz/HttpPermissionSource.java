package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

public final class HttpPermissionSource implements PermissionSource {
    private final RestClient client;
    private final ServiceTokenProvider tokens;
    private final AuthzProperties.Headers headers;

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
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token());
            var identity = AuthzIdentity.current(headers);
            if (identity.traceparent() != null) {
                request.header(headers.getTraceparent(), identity.traceparent());
            }
            if (identity.requestId() != null) {
                request.header(headers.getRequestId(), identity.requestId());
            }
            var snapshot = request.retrieve()
                    .onStatus(status -> status.is4xxClientError(), (outgoing, response) -> {
                        throw new PermissionSourceRejectedException();
                    }).body(PermissionSnapshot.class);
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

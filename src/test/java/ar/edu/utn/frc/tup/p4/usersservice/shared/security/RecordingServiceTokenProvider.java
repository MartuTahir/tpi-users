package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Test double that records what token was requested and returns a fixed token. */
public class RecordingServiceTokenProvider implements ServiceTokenProvider {

    /** Last request as {@code audience scopes}. */
    public final AtomicReference<String> request = new AtomicReference<>();

    /** Organization of the last organization-scoped request, or null for an orgless one. */
    public final AtomicReference<UUID> organization = new AtomicReference<>();

    /** Thrown by every token request when set. */
    public volatile RuntimeException failure;

    @Override
    public String tokenFor(String audience, Set<String> scopes) {
        request.set(audience + " " + String.join(",", scopes));
        organization.set(null);
        return token();
    }

    @Override
    public String tokenFor(String audience, Set<String> scopes, UUID organizationId) {
        request.set(audience + " " + String.join(",", scopes));
        organization.set(organizationId);
        return token();
    }

    private String token() {
        if (failure != null) {
            throw failure;
        }
        return "svc-token";
    }
}

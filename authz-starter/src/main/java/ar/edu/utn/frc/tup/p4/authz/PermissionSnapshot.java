package ar.edu.utn.frc.tup.p4.authz;

import java.util.Set;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Immutable effective permissions supplied by Users or a local calculation. */
public record PermissionSnapshot(
        @JsonProperty("user_id") UUID userId,
        @JsonProperty("organization_id") UUID organizationId,
        long version,
        Set<String> permissions) {
    public PermissionSnapshot {
        java.util.Objects.requireNonNull(userId, "userId");
        permissions = Set.copyOf(permissions);
        if (version < 0) { throw new IllegalArgumentException("Version cannot be negative"); }
    }
}

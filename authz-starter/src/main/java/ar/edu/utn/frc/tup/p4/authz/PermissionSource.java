package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

/** Implement directly in Users to avoid an HTTP call to itself. */
@FunctionalInterface
public interface PermissionSource {
    PermissionSnapshot load(UUID userId);
}

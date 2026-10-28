package ar.edu.utn.frc.tup.p4.authz;

/** Override to mirror a service's existing role policy in off/shadow modes. */
@FunctionalInterface
public interface LegacyAuthorization {
    boolean allowed(AuthzIdentity identity, String[] legacyRoles);

    static LegacyAuthorization headerRoles() {
        return (identity, roles) -> identity.valid() && (roles.length == 0
                || java.util.Arrays.stream(roles).anyMatch(identity.roles()::contains));
    }
}

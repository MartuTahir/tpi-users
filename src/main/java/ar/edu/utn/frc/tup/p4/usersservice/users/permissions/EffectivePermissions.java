package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.HashSet;
import java.util.Set;

/**
 * The permissions an account really has: those of its packs plus the added
 * ones, minus the denied ones. A denial wins over any pack or extra, also
 * when two packs grant the same permission.
 */
public final class EffectivePermissions {

    private EffectivePermissions() { }

    /**
     * Computes the effective permissions.
     *
     * @param grants what the account was given
     * @param usable {@code false} for a blocked or deactivated account, or
     *     one of a suspended organization, which has nothing
     * @return the permissions, empty when the account is not usable
     */
    public static Set<String> of(AccessGrants grants, boolean usable) {
        if (!usable) {
            return Set.of();
        }
        Set<String> result = new HashSet<>();
        grants.packs().forEach(result::addAll);
        result.addAll(grants.extras());
        result.removeAll(grants.denials());
        return Set.copyOf(result);
    }
}

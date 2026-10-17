package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * What an account was given: the permissions of each of its packs, the ones
 * added to it and the ones denied to it. Copied on creation.
 *
 * @param packs the permissions of every pack assigned to the account
 * @param extras permissions added to the account alone
 * @param denials permissions denied to the account; a denial always wins
 */
public record AccessGrants(Collection<Set<String>> packs, Set<String> extras, Set<String> denials) {

    /** Copies every collection so the grants cannot change afterwards. */
    public AccessGrants {
        packs = packs.stream().<Set<String>>map(Set::copyOf).toList();
        extras = Set.copyOf(extras);
        denials = Set.copyOf(denials);
    }

    /**
     * Returns grants with nothing in them.
     *
     * @return no packs, no extras, no denials
     */
    public static AccessGrants none() {
        return new AccessGrants(List.of(), Set.of(), Set.of());
    }
}

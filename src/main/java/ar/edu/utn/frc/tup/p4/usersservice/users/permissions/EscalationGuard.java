package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.HashSet;
import java.util.Set;

/**
 * Nobody grants what they do not have. Building a pack, assigning it, adding
 * a permission, removing a denial and editing a pack already assigned all
 * come down to the same test: whatever the target gains, the actor holds.
 */
// Javadoc kept whole: each @param and @throws needs its line.
@SuppressWarnings("PMD.CommentSize")
public final class EscalationGuard {

    private EscalationGuard() { }

    /**
     * Requires that the actor holds every permission being granted.
     *
     * @param actor the effective permissions of whoever makes the change
     * @param wanted the permissions the change gives
     * @throws PermissionRuleException with {@code ESCALATION} when the actor
     *     lacks any of them
     */
    public static void requireHeld(Set<String> actor, Set<String> wanted) {
        Set<String> missing = new HashSet<>(wanted);
        missing.removeAll(actor);
        if (!missing.isEmpty()) {
            throw new PermissionRuleException(PermissionRuleException.Rule.ESCALATION, missing,
                    "the actor does not hold " + missing.size() + " of the permissions being granted");
        }
    }

    /**
     * Requires that a change gives the target nothing the actor lacks.
     * The gain is what is effective after and was not before, so removing
     * a denial counts, and so does self-assignment.
     *
     * @param actor the effective permissions of whoever makes the change
     * @param before the target's grants before the change
     * @param after the target's grants after the change
     * @throws PermissionRuleException with {@code ESCALATION} when the target
     *     would gain a permission the actor lacks
     */
    public static void requireNoEscalation(Set<String> actor, AccessGrants before, AccessGrants after) {
        Set<String> gain = new HashSet<>(EffectivePermissions.of(after, true));
        gain.removeAll(EffectivePermissions.of(before, true));
        requireHeld(actor, gain);
    }
}

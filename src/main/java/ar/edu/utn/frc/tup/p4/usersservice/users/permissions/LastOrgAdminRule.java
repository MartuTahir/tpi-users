package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * An organization must keep an administrator: an active account with the
 * system pack {@code ORG_ADMIN} and no denial on its permissions. A copy of
 * the pack does not count. The caller runs this inside a transaction that
 * locks the organization and answers 409 when it throws.
 */
// Javadoc kept whole: each @param and @throws needs its line.
@SuppressWarnings("PMD.CommentSize")
public final class LastOrgAdminRule {

    private LastOrgAdminRule() { }

    /**
     * The facts about one account that decide whether it counts.
     *
     * @param accountId the account
     * @param active whether the account is active (not blocked, deleted or
     *     deactivated)
     * @param holdsSystemPack whether it holds the system pack
     *     {@code ORG_ADMIN}, not a copy
     * @param deniedOnPack whether it has a denial on a permission of that pack
     */
    public record AdminState(UUID accountId, boolean active, boolean holdsSystemPack, boolean deniedOnPack) {

        /**
         * Tells whether the account counts as an administrator.
         *
         * @return {@code true} when active, holding the pack and not denied
         */
        public boolean qualifies() {
            return active && holdsSystemPack && !deniedOnPack;
        }
    }

    /**
     * Tells whether any denial hits a permission of the {@code ORG_ADMIN} pack.
     *
     * @param packPermissions the permissions of the system pack
     * @param denials the denials of one account
     * @return {@code true} when at least one denial is on the pack
     */
    public static boolean deniedOnPack(Set<String> packPermissions, Set<String> denials) {
        return denials.stream().anyMatch(packPermissions::contains);
    }

    /**
     * Counts the accounts that count as administrator.
     *
     * @param accounts the accounts of one organization
     * @return how many qualify
     */
    public static long qualifying(Collection<AdminState> accounts) {
        return accounts.stream().filter(AdminState::qualifies).count();
    }

    /**
     * Requires that a change does not leave the organization with none. One
     * that already had none is not blocked: the platform repairs it.
     *
     * @param before the accounts of the organization before the change
     * @param after the accounts of the organization after the change
     * @throws PermissionRuleException with {@code LAST_ORG_ADMIN} when the
     *     change would leave none
     */
    public static void requireOneLeft(Collection<AdminState> before, Collection<AdminState> after) {
        if (qualifying(before) > 0 && qualifying(after) == 0) {
            throw new PermissionRuleException(PermissionRuleException.Rule.LAST_ORG_ADMIN, Set.of(),
                    "the organization would be left without an administrator");
        }
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;

import java.util.Set;
import java.util.TreeSet;

/**
 * A permission exists only if the catalogue declares it, and an account may
 * hold only the scope of its kind: organization accounts never get a
 * platform permission, platform accounts never an organization one.
 */
// Javadoc kept whole: each @param and @throws needs its line.
@SuppressWarnings("PMD.CommentSize")
public final class ScopeRules {

    private ScopeRules() { }

    /**
     * Requires every code to be declared and of the scope the kind may hold.
     *
     * @param catalogue the loaded permission catalogue
     * @param kind the kind of account that would hold them
     * @param codes the permissions to check
     * @throws PermissionRuleException with {@code UNKNOWN_PERMISSION} or
     *     {@code WRONG_SCOPE} when a code breaks the rule
     */
    public static void requireAllowed(PermissionCatalog catalogue, AccountKind kind, Set<String> codes) {
        Set<String> unknown = new TreeSet<>();
        Set<String> wrong = new TreeSet<>();
        for (String code : codes) {
            catalogue.find(code).ifPresentOrElse(entry -> {
                if (!entry.scope().equals(kind.scope())) {
                    wrong.add(code);
                }
            }, () -> unknown.add(code));
        }
        if (!unknown.isEmpty()) {
            throw new PermissionRuleException(PermissionRuleException.Rule.UNKNOWN_PERMISSION, unknown,
                    unknown.size() + " permission(s) are not in the catalogue");
        }
        if (!wrong.isEmpty()) {
            throw new PermissionRuleException(PermissionRuleException.Rule.WRONG_SCOPE, wrong,
                    wrong.size() + " permission(s) are not of scope " + kind.scope());
        }
    }
}

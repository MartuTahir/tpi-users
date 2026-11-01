package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.Set;
import java.util.TreeSet;

/**
 * A change to permissions that breaks a rule of the model. The service layer
 * maps each {@link Rule} to its HTTP answer; this class stays free of HTTP.
 */
public class PermissionRuleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The rule that was broken. */
    public enum Rule {

        /** Granting something the actor does not have. */
        ESCALATION,

        /** A code that the catalogue does not declare. */
        UNKNOWN_PERMISSION,

        /** A permission whose scope the account kind may not hold. */
        WRONG_SCOPE,

        /** A change that leaves an organization without administrator. */
        LAST_ORG_ADMIN,

        /** A change that leaves the platform without an active super-admin. */
        LAST_PLATFORM_ADMIN,

        /** The actor lacks the permission needed to make the change at all. */
        MISSING_PERMISSION,

        /** A missing resource, or one of another organization (answered alike). */
        NOT_FOUND,

        /** A change that clashes with the current state, such as an assigned pack. */
        CONFLICT,

        /** A pack name already used by another live pack of the same scope. */
        PACK_NAME_TAKEN
    }

    /** The rule broken. */
    private final Rule broken;

    /** The permissions involved, sorted so messages are stable. */
    private final transient Set<String> involved;

    /**
     * Creates the exception.
     *
     * @param violated the rule that was broken
     * @param affected the permissions involved, possibly empty
     * @param message what happened
     */
    public PermissionRuleException(Rule violated, Set<String> affected, String message) {
        super(message);
        this.broken = violated;
        this.involved = new TreeSet<>(affected);
    }

    /**
     * Returns the rule that was broken.
     *
     * @return the rule
     */
    public Rule rule() {
        return broken;
    }

    /**
     * Returns the permissions involved.
     *
     * @return a sorted copy of the permissions
     */
    public Set<String> permissions() {
        return new TreeSet<>(involved);
    }
}

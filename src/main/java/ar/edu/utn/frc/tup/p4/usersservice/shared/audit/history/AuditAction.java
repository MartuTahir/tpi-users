package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What an entry of the audit log did, read from the columns it changed. The
 * log stores states, not names of actions, so this is the one place that names
 * them: the response carries it and the order by action uses the same rules.
 */
public enum AuditAction {

    /** The first state of a record. */
    CREATED,

    /** The logical-deletion instant was set. */
    REMOVED,

    /** The logical-deletion instant was cleared. */
    RESTORED,

    /** The role of an account changed. */
    ROLE_CHANGED,

    /** The state of an account, an invitation or an access request changed. */
    STATUS_CHANGED,

    /** A write that changed none of the columns the log shows. */
    UNCHANGED,

    /** Any other change. */
    UPDATED;

    /** Snapshot column of the logical-deletion instant. */
    public static final String DELETED_AT = "deleted_at";

    /** Snapshot column of the role of an account. */
    public static final String ROLE = "role";

    /** The column that holds the state of a kind whose life is a sequence of states. */
    private static final Map<AuditEntityType, String> STATUS_COLUMNS = new EnumMap<>(AuditEntityType.class);

    static {
        STATUS_COLUMNS.put(AuditEntityType.USER, "account_status");
        STATUS_COLUMNS.put(AuditEntityType.STAFF_INVITATION, "state");
        STATUS_COLUMNS.put(AuditEntityType.WHITELIST_REQUEST, "status");
    }

    /**
     * @param type a kind of audited entity
     * @return the snapshot column that holds its state, empty when the kind has none
     */
    public static Optional<String> statusColumn(AuditEntityType type) {
        return Optional.ofNullable(STATUS_COLUMNS.get(type));
    }

    /**
     * @param type a kind of audited entity
     * @return whether a change of {@link #ROLE} is a role change: only for an account
     */
    public static boolean hasRole(AuditEntityType type) {
        return type == AuditEntityType.USER;
    }

    /**
     * Names what an entry did; the first rule that matches wins.
     *
     * @param type the kind of audited entity
     * @param snapshot the state the entry holds
     * @param changed the columns that changed, null for a first state
     * @return the action
     */
    public static AuditAction of(AuditEntityType type, Map<String, Object> snapshot, List<String> changed) {
        if (changed == null) {
            return CREATED;
        }
        if (changed.contains(DELETED_AT)) {
            return snapshot.get(DELETED_AT) == null ? RESTORED : REMOVED;
        }
        if (hasRole(type) && changed.contains(ROLE)) {
            return ROLE_CHANGED;
        }
        if (statusColumn(type).filter(changed::contains).isPresent()) {
            return STATUS_CHANGED;
        }
        return changed.isEmpty() ? UNCHANGED : UPDATED;
    }
}

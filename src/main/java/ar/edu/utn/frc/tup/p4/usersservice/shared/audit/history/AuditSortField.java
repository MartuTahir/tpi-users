package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Columns the audit log can be ordered by. Each one is something the service
 * stores; the kind of event is not among them because it is read from
 * {@code changed_fields} and has no stored name.
 */
public enum AuditSortField {

    /** Instant the state was written. */
    CHANGED_AT("changed_at"),

    /** Who wrote the state: the person's names, else the service name. */
    ACTOR("actor"),

    /** Kind of audited entity, by its {@link AuditEntityType} name. */
    ENTITY("entity"),

    /** The audited record, by its readable field (names, email, client id, user name). */
    SUBJECT("subject");

    /** Name of the column in the {@code sort} parameter. */
    private final String wireName;

    AuditSortField(String name) {
        this.wireName = name;
    }

    /**
     * @return the name of the column in the {@code sort} parameter
     */
    public String wire() {
        return wireName;
    }

    /**
     * @param name a column name as it travels
     * @return the column with that name, empty when there is none
     */
    public static Optional<AuditSortField> fromWire(String name) {
        return Arrays.stream(values()).filter(field -> field.wireName.equals(name)).findFirst();
    }

    /**
     * @return every column name the {@code sort} parameter accepts
     */
    public static List<String> wireNames() {
        return Arrays.stream(values()).map(AuditSortField::wire).toList();
    }
}

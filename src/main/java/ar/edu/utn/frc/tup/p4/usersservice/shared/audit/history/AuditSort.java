package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;

import java.util.List;
import java.util.Locale;

/**
 * Order of an audit search: one column and a direction.
 *
 * @param field     the column to order by
 * @param ascending whether the smallest value comes first
 */
public record AuditSort(AuditSortField field, boolean ascending) {

    /** The order of a search that asks for none: newest first. */
    public static final AuditSort NEWEST_FIRST = new AuditSort(AuditSortField.CHANGED_AT, false);

    /** Wire name of the parameter, for error items. */
    private static final String PARAMETER = "sort";

    /** Ascending direction as it travels. */
    private static final String ASCENDING = "asc";

    /** Descending direction as it travels. */
    private static final String DESCENDING = "desc";

    /** Parts of a parameter that names a field and no direction. */
    private static final int FIELD_ONLY = 1;

    /** Parts of a parameter that names a field and a direction. */
    private static final int FIELD_AND_DIRECTION = 2;

    /**
     * Reads a {@code sort} parameter, {@code <field>,<asc|desc>}. The direction
     * may be left out and is then ascending.
     *
     * @param raw the parameter as received; null or blank means newest first
     * @return the order it asks for
     * @throws ApiException a 400 when the field is unknown or the direction is invalid
     */
    public static AuditSort parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return NEWEST_FIRST;
        }
        String[] parts = raw.split(",", -1);
        AuditSortField field = AuditSortField.fromWire(parts[0].trim())
                .orElseThrow(() -> ApiException.invalidValue(
                        "Parameter 'sort' names a field the log cannot be ordered by.",
                        PARAMETER, AuditSortField.wireNames()));
        if (parts.length == FIELD_ONLY) {
            return new AuditSort(field, true);
        }
        String direction = parts[1].trim().toLowerCase(Locale.ROOT);
        boolean known = ASCENDING.equals(direction) || DESCENDING.equals(direction);
        if (parts.length > FIELD_AND_DIRECTION || !known) {
            throw ApiException.invalidValue(
                    "Parameter 'sort' must be one field and one direction, as in 'actor,asc'.",
                    PARAMETER, List.of(ASCENDING, DESCENDING));
        }
        return new AuditSort(field, ASCENDING.equals(direction));
    }

    /**
     * @return whether this is the order of a search that asks for none
     */
    public boolean isNewestFirst() {
        return field == AuditSortField.CHANGED_AT && !ascending;
    }
}

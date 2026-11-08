package ar.edu.utn.frc.tup.p4.usersservice.privacy.inventory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The personal-data inventory of the users service: tables, catalog key
 * (so category A/B/C/D) and personal columns. The data lives in
 * privacy/users-data-inventory.txt; InventoryCoverageIT fails when a column
 * is not classified.
 */
public final class UsersDataInventory {

    /** Columns that carry no personal data on any table. */
    public static final Set<String> GLOBAL_TECHNICAL = Set.of(
            "id", "organization_id", "created_at", "updated_at", "deleted_at",
            "version", "lock_version", "created_user", "last_updated_user",
            "created_service", "last_updated_service", "created_trace_id",
            "last_updated_trace_id", "trace_id", "request_id", "scope_key");

    /** Position of the data key in a line of the inventory file. */
    private static final int KEY = 1;
    /** Position of the purge path. */
    private static final int PURGE = 2;
    /** Position of the personal columns. */
    private static final int PERSONAL = 3;
    /** Position of the extra technical columns. */
    private static final int TECHNICAL = 4;

    /** Classified tables, by table name. */
    private static final Map<String, Entry> TABLES = load();

    /**
     * One classified table.
     * @param table     table name
     * @param dataKey   catalog key, or null when not personal
     * @param personal  personal columns
     * @param technical extra non-personal columns
     * @param purgePath how a logical delete is finally removed
     */
    public record Entry(String table, String dataKey, Set<String> personal,
                        Set<String> technical, String purgePath) {

        /** @return whether the table holds personal data */
        public boolean isPersonal() {
            return dataKey != null;
        }
    }

    private UsersDataInventory() {
    }

    /** @return every classified table */
    public static Map<String, Entry> entries() {
        return TABLES;
    }

    private static Map<String, Entry> load() {
        try (InputStream in = UsersDataInventory.class
                .getResourceAsStream("/privacy/users-data-inventory.txt");
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            Map<String, Entry> result = new LinkedHashMap<>();
            reader.lines().filter(line -> !line.isBlank() && line.charAt(0) != '#')
                    .map(UsersDataInventory::parse)
                    .forEach(entry -> result.put(entry.table(), entry));
            return Map.copyOf(result);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the data inventory", e);
        }
    }

    private static Entry parse(String line) {
        String[] parts = line.split("\\|", -1);
        return new Entry(parts[0].trim(), dash(parts[KEY]), columns(parts[PERSONAL]),
                columns(parts[TECHNICAL]), dash(parts[PURGE]));
    }

    private static String dash(String value) {
        String trimmed = value.trim();
        return "-".equals(trimmed) ? null : trimmed;
    }

    private static Set<String> columns(String value) {
        return Arrays.stream(value.split(",")).map(String::trim)
                .filter(column -> !column.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }
}

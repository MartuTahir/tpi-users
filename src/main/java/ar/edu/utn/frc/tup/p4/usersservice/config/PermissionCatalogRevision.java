package ar.edu.utn.frc.tup.p4.usersservice.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Recomputes the revision compose stamps on the catalogue: the SHA-256 of the
 * sorted-key, compact JSON of the permission list with non-ASCII escaped, as
 * {@code render_registry.py} hashes it.
 */
final class PermissionCatalogRevision {

    /** First printable ASCII character: anything below it is escaped. */
    private static final char FIRST_PRINTABLE = ' ';

    /** Last printable ASCII character: DEL and everything above it is escaped. */
    private static final char LAST_PRINTABLE = '~';

    /** Initial buffer size; the canonical JSON of a catalogue is far larger. */
    private static final int JSON_CAPACITY = 64;

    private PermissionCatalogRevision() { }

    /**
     * Computes the revision of a permission list.
     *
     * @param entries the permissions in file order
     * @return the lowercase hex SHA-256
     */
    // Flat serializer: one branch per optional field of the canonical JSON.
    @SuppressWarnings("PMD.CognitiveComplexity")
    static String of(List<PermissionCatalog.Entry> entries) {
        StringBuilder json = new StringBuilder(JSON_CAPACITY);
        json.append('[');
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            PermissionCatalog.Entry entry = entries.get(i);
            json.append('{');
            field(json, "code", entry.code()).append(',');
            if (!entry.defaultPacks().isEmpty()) {
                json.append("\"default_packs\":[");
                for (int p = 0; p < entry.defaultPacks().size(); p++) {
                    if (p > 0) {
                        json.append(',');
                    }
                    string(json, entry.defaultPacks().get(p));
                }
                json.append("],");
            }
            field(json, "description", entry.description()).append(',');
            field(json, "label", entry.label()).append(',');
            if (entry.reason() != null) {
                field(json, "reason", entry.reason()).append(',');
            }
            field(json, "scope", entry.scope()).append(',');
            field(json, "service", entry.service());
            json.append('}');
        }
        json.append(']');
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.toString().getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static StringBuilder field(StringBuilder out, String name, String value) {
        out.append('"').append(name).append("\":");
        string(out, value);
        return out;
    }

    private static void string(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c >= FIRST_PRINTABLE && c <= LAST_PRINTABLE) {
                        out.append(c);
                    } else {
                        out.append(String.format("\\u%04x", (int) c));
                    }
                }
            }
        }
        out.append('"');
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.privacy.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Builds the {@code users.json} part of an access export: what this service
 * holds about one person, and nothing about anybody else. Columns that carry
 * secrets (hashes, tokens, keys, ciphertext) are never exported.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Component
public class UsersDataExporter {

    /** Columns that never leave the service. */
    private static final Pattern SECRET = Pattern.compile("(?i).*(hash|secret|token|password|cipher|nonce|"
            + "_key$|lock_version).*");

    /** Tables keyed by the person: {table, key column}. */
    private static final String[][] TABLES = {
        {"user_profile_details", "user_id"},
        {"notification_preferences", "user_id"},
        {"user_git_provider_links", "user_id"},
        {"login_history", "user_id"},
        {"privacy_objections", "user_id"},
        {"ai_transfer_consents", "user_id"},
        {"data_requests", "user_id"},
    };

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Serializer. */
    private final ObjectMapper mapper;

    /**
     * @param jdbcTemplate JDBC access
     * @param objectMapper serializer
     */
    public UsersDataExporter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbc = jdbcTemplate;
        this.mapper = objectMapper;
    }

    /**
     * @param userId the person
     * @return the JSON document, UTF-8
     */
    public byte[] export(UUID userId) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("account", clean(jdbc.queryForList("SELECT * FROM users WHERE id = ?", userId.toString())));
        for (String[] table : TABLES) {
            document.put(table[0], clean(jdbc.queryForList("SELECT * FROM " + table[0] + " WHERE "
                    + table[1] + " = ?", userId.toString())));
        }
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(document)
                    .getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write the export", e);
        }
    }

    private static List<Map<String, Object>> clean(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> copy = new LinkedHashMap<>();
            row.forEach((column, value) -> {
                if (!SECRET.matcher(column).matches() && !(value instanceof byte[])) {
                    copy.put(column, value);
                }
            });
            return copy;
        }).toList();
    }
}

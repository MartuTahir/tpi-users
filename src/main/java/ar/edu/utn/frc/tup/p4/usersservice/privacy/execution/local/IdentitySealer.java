package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import ar.edu.utn.frc.tup.p4.privacy.util.LegajoHasher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyCrypto;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Seals the identity of an erased person (category C): name, e-mail and
 * student number are encrypted with the seal key until {@code retain_until},
 * and only the HMAC of the student number is kept, per organization, so that
 * number is never reused there. Nothing here can be undone without the key.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Component
public class IdentitySealer {

    /** Json key. */
    private static final String FIRST_NAMES = "first_names";

    /** Json key. */
    private static final String LAST_NAMES = "last_names";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Encryption. */
    private final PrivacyCrypto crypto;

    /** Serializer. */
    private final ObjectMapper mapper;

    /** HMAC key of the student numbers. */
    private final String pepper;

    /**
     * @param jdbcTemplate JDBC access
     * @param sealer       encryption
     * @param objectMapper serializer
     * @param legajoPepper PRIVACY_LEGAJO_PEPPER
     */
    public IdentitySealer(JdbcTemplate jdbcTemplate, PrivacyCrypto sealer, ObjectMapper objectMapper,
                          @Value("${users.privacy.legajo-pepper:}") String legajoPepper) {
        this.jdbc = jdbcTemplate;
        this.crypto = sealer;
        this.mapper = objectMapper;
        this.pepper = legajoPepper;
    }

    /**
     * Seals the identity and retires the student number.
     *
     * @param userId      the person
     * @param scopeKey    organization id or PLATFORM
     * @param retainUntil end of the category C term
     * @param now         the instant of the erasure
     * @return the sealed identity, or null when the person was already sealed
     */
    public JsonNode seal(UUID userId, String scopeKey, LocalDateTime retainUntil, LocalDateTime now) {
        List<JsonNode> rows = jdbc.query("SELECT first_names, last_names, email, legajo FROM users "
                + "WHERE id = ? AND anonymized_at IS NULL", (rs, row) -> {
            ObjectNode node = mapper.createObjectNode();
            node.put(FIRST_NAMES, rs.getString(FIRST_NAMES));
            node.put(LAST_NAMES, rs.getString(LAST_NAMES));
            node.put("email", rs.getString("email"));
            node.put("legajo", rs.getString("legajo"));
            return node;
        }, userId.toString());
        if (rows.isEmpty()) {
            return null;
        }
        JsonNode identity = rows.get(0);
        try {
            PrivacyCrypto.Sealed sealed = crypto.seal(mapper.writeValueAsString(identity));
            jdbc.update("INSERT INTO user_identity_sealed (user_id, scope_key, ciphertext, nonce, "
                    + "key_version, retain_until, sealed_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    userId.toString(), scopeKey, sealed.ciphertext(), sealed.nonce(),
                    PrivacyCrypto.KEY_VERSION, retainUntil, now);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the identity", e);
        }
        String legajo = identity.path("legajo").isNull() ? null : identity.path("legajo").asText();
        if (legajo != null && !legajo.isBlank()) {
            jdbc.update("INSERT IGNORE INTO retired_legajos (legajo_hmac, scope_key, retired_at) "
                    + "VALUES (?, ?, ?)", LegajoHasher.hash(key(), legajo), scopeKey, now);
        }
        return identity;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @param legajo   a student number
     * @return whether it was retired in that organization
     */
    public boolean isRetired(String scopeKey, String legajo) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM retired_legajos WHERE scope_key = ? "
                + "AND legajo_hmac = ?", Integer.class, scopeKey, LegajoHasher.hash(key(), legajo));
        return count != null && count > 0;
    }

    private byte[] key() {
        if (pepper == null || pepper.isBlank()) {
            throw new IllegalStateException("PRIVACY_LEGAJO_PEPPER is not configured");
        }
        return pepper.getBytes(StandardCharsets.UTF_8);
    }
}

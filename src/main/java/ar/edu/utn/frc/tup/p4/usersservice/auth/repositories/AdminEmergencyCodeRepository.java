package ar.edu.utn.frc.tup.p4.usersservice.auth.repositories;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.Optional;

/** Explicit SQL for the isolated emergency-code lifecycle; rows are never deleted. */
@Repository
@SuppressWarnings("PMD.CommentSize")
public class AdminEmergencyCodeRepository {

    /** Joins the same datasource transaction as the existing JPA outbox. */
    private final JdbcTemplate jdbc;

    /**
     * Creates the SQL adapter.
     * @param jdbcTemplate transaction-aware datasource access
     */
    public AdminEmergencyCodeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * Retires outstanding codes before replacing one, under the account lock.
     * @param userId owner
     * @param now server instant
     */
    public void retire(UUID userId, Instant now) {
        jdbc.update("UPDATE admin_emergency_code SET retired_at = ?"
                + " WHERE user_id = ? AND used_at IS NULL AND retired_at IS NULL",
                Timestamp.from(now), userId.toString());
    }

    /**
     * Persists only the keyed digest and lifecycle metadata.
     * @param reference recovery reference
     * @param userId owner
     * @param hash purpose-separated digest
     * @param now issuance instant
     * @param expiresAt exclusive validity boundary
     */
    public void insert(UUID reference, UUID userId, String hash, Instant now, Instant expiresAt) {
        jdbc.update("INSERT INTO admin_emergency_code (id, user_id, code_hash, issued_at, expires_at) VALUES (?, ?, ?, ?, ?)",
                reference.toString(), userId.toString(), hash, Timestamp.from(now), Timestamp.from(expiresAt));
    }

    /**
     * Claims one live, unexpired code under the locked owner account.
     * @param userId eligible owner
     * @param hash purpose-separated digest
     * @param now server instant
     * @return the claimed reference, or empty for every invalid state
     */
    public Optional<UUID> consume(UUID userId, String hash, Instant now) {
        var references = jdbc.queryForList("SELECT id FROM admin_emergency_code WHERE user_id = ? AND code_hash = ?"
                + " AND used_at IS NULL AND retired_at IS NULL AND issued_at <= ? AND expires_at > ?",
                String.class, userId.toString(), hash, Timestamp.from(now), Timestamp.from(now));
        if (references.isEmpty()) {
            return Optional.empty();
        }
        String reference = references.getFirst();
        int changed = jdbc.update("UPDATE admin_emergency_code SET used_at = ? WHERE id = ?"
                + " AND used_at IS NULL AND retired_at IS NULL AND expires_at > ?",
                Timestamp.from(now), reference, Timestamp.from(now));
        return changed == 1 ? Optional.of(UUID.fromString(reference)) : Optional.empty();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.auth.entities;

import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.AgentScopes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.SortedSet;
import java.util.UUID;

/**
 * A personal access token (PAT) of a professor's agent. Only the SHA-256 of the secret is
 * stored; the secret itself exists once, in the creation response. Not an
 * {@code @AuditedTable}: the evidence goes to the outbox, and a history table would copy the hash.
 */
@Entity
@Table(name = "agent_personal_access_tokens")
@SuppressWarnings("PMD.CommentSize")
public class AgentPersonalAccessToken {

    /** Column definition shared by every UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Length of the client id column. */
    public static final int CLIENT_ID_LENGTH = 64;

    /** Length of the label column. */
    public static final int LABEL_LENGTH = 80;

    /** Length of the hash column: SHA-256 in base64url without padding. */
    public static final int HASH_LENGTH = 43;

    /** Length of the revoke reason column. */
    public static final int REASON_LENGTH = 32;

    /** Length of the scopes column. */
    public static final int SCOPES_LENGTH = 120;

    /** Where a token stands, derived from the revocation and expiry columns. */
    public enum Status {
        /** Can be exchanged. */
        ACTIVE,
        /** Past its expiry. */
        EXPIRED,
        /** Revoked by the owner or the system. */
        REVOKED
    }

    /** Token id, also the {@code pat_id} claim. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Owner. */
    @Column(name = "professor_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID professorId;

    /** Organization of the owner when the token was created; never changes. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Agent client, for example {@code claude-code}. */
    @Column(name = "client_id", nullable = false, updatable = false, length = CLIENT_ID_LENGTH)
    private String clientId;

    /** Free text the owner uses to recognise the token. */
    @Column(name = "label", nullable = false, updatable = false, length = LABEL_LENGTH)
    private String label;

    /** SHA-256 of the secret, base64url without padding. */
    @Column(name = "token_hash", nullable = false, updatable = false, length = HASH_LENGTH, columnDefinition = "CHAR(43)")
    private String tokenHash;

    /** Last four characters of the secret. */
    @Column(name = "token_hint", nullable = false, updatable = false, columnDefinition = "CHAR(4)")
    private String tokenHint;

    /** Space-separated, sorted scopes. */
    @Column(name = "scopes", nullable = false, updatable = false, length = SCOPES_LENGTH)
    private String scopes;

    /** Creation instant. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Last successful exchange, or null. */
    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    /** Instant after which the token cannot be exchanged. */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** Revocation instant, or null while it stands. */
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Who revoked it; null when the system did. */
    @Column(name = "revoked_by", columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID revokedBy;

    /** Why it was revoked. */
    @Column(name = "revoke_reason", length = REASON_LENGTH)
    private String revokeReason;

    /** Required by JPA. */
    protected AgentPersonalAccessToken() {
        // Hibernate instantiates the entity through this.
    }

    /**
     * Creates a token that has not been saved yet.
     *
     * @param professorId owner
     * @param organizationId owner's organization
     * @param clientId agent client
     * @param label recognisable name
     * @param tokenHash SHA-256 of the secret
     * @param tokenHint last four characters of the secret
     * @param scopes granted scopes
     * @param now creation instant
     * @param expiresAt expiry instant
     * @return a new, unsaved token
     */
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public static AgentPersonalAccessToken create(UUID professorId, UUID organizationId, String clientId,
                                                  String label, String tokenHash, String tokenHint,
                                                  SortedSet<String> scopes, Instant now, Instant expiresAt) {
        AgentPersonalAccessToken token = new AgentPersonalAccessToken();
        token.id = UUID.randomUUID();
        token.professorId = professorId;
        token.organizationId = organizationId;
        token.clientId = clientId;
        token.label = label;
        token.tokenHash = tokenHash;
        token.tokenHint = tokenHint;
        token.scopes = AgentScopes.join(scopes);
        token.createdAt = now;
        token.expiresAt = expiresAt;
        return token;
    }

    /**
     * Marks the token revoked. A token that is already revoked keeps its first revocation.
     *
     * @param now revocation instant
     * @param by the owner, or null when the system revokes
     * @param reason why
     * @return true when this call revoked it
     */
    public boolean revoke(Instant now, UUID by, AgentTokenRevoker.Reason reason) {
        if (revokedAt != null) {
            return false;
        }
        this.revokedAt = now;
        this.revokedBy = by;
        this.revokeReason = reason.name();
        return true;
    }

    /**
     * Derives the status at an instant.
     *
     * @param now the instant to judge at
     * @return revoked first, then expired, otherwise active
     */
    public Status statusAt(Instant now) {
        if (revokedAt != null) {
            return Status.REVOKED;
        }
        return expiresAt.isAfter(now) ? Status.ACTIVE : Status.EXPIRED;
    }

    /** @return the token id */
    public UUID getId() {
        return id;
    }

    /** @return the owner */
    public UUID getProfessorId() {
        return professorId;
    }

    /** @return the organization the token belongs to */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the agent client */
    public String getClientId() {
        return clientId;
    }

    /** @return the owner's label */
    public String getLabel() {
        return label;
    }

    /** @return the SHA-256 of the secret */
    public String getTokenHash() {
        return tokenHash;
    }

    /** @return the last four characters of the secret */
    public String getTokenHint() {
        return tokenHint;
    }

    /** @return the granted scopes, sorted */
    public SortedSet<String> getScopes() {
        return AgentScopes.split(scopes);
    }

    /** @return the creation instant */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** @return the last exchange instant, or null */
    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    /** @return the expiry instant */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /** @return the revocation instant, or null */
    public Instant getRevokedAt() {
        return revokedAt;
    }

    /** @return the revoking owner, or null */
    public UUID getRevokedBy() {
        return revokedBy;
    }

    /** @return the revocation reason name, or null */
    public String getRevokeReason() {
        return revokeReason;
    }

    /**
     * Redacted on purpose: the hash is as good as the secret for anyone who can read a log.
     *
     * @return a text with the id only
     */
    @Override
    public String toString() {
        return "AgentPersonalAccessToken[id=" + id + "]";
    }
}

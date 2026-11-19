package ar.edu.utn.frc.tup.p4.usersservice.auth.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditExclude;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * OAuth-style service client: a non-person principal that authenticates against
 * this service using a client id and a hashed shared secret.
 *
 * <p>The row carries the scopes it is allowed to request (DEC-20 rule 3: a list
 * is a child table, never a column) and inherits soft-deletion and audit
 * behavior from {@link BaseSoftDeletableEntity}.
 */
@Entity
@Table(name = "service_clients")
@AuditedTable
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public class ServiceClient extends BaseSoftDeletableEntity {

    /** Public identifier the client presents when authenticating. */
    @Column(name = "client_id")   private String clientId;
    /** BCrypt hash of the shared secret; never the plaintext. */
    @AuditExclude
    @Column(name = "secret_hash") private String secretHash;
    /** Free-form description shown to operators (purpose, owner, contact). */
    @Column(name = "description")
    private String description;

    /** DEC-20 rule 3: a list is a child table, never a column. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "service_client_scopes",
                     joinColumns = @JoinColumn(name = "service_client_id"))
    @Column(name = "scope")
    private Set<String> allowedScopes = new HashSet<>();

    /** Explicit token types this client may request; empty means deny by default. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "service_client_token_types",
                     joinColumns = @JoinColumn(name = "service_client_id"))
    @Column(name = "token_type")
    private Set<String> allowedTokenTypes = new HashSet<>();

    /** Required by JPA. */
    protected ServiceClient() {
        // Hibernate instantiates the entity through this; nothing to set up here.
    }

    /**
     * Factory that builds a new client with timestamps populated.
     *
     * @param clientId    the public client identifier.
     * @param secretHash  the BCrypt hash of the shared secret.
     * @param description free-form description shown to operators.
     * @param scopes      the scopes the client is allowed to request.
     * @return a new, unsaved {@link ServiceClient}.
     */
    public static ServiceClient create(String clientId, String secretHash,
                                      String description, Set<String> scopes) {
        return create(clientId, secretHash, description, scopes, Set.of());
    }

    /**
     * Creates a client with explicit scopes and token type grants.
     *
     * @param clientId the public client identifier
     * @param secretHash the BCrypt hash of the shared secret
     * @param description operator-facing description
     * @param scopes scopes the client can request
     * @param tokenTypes token types explicitly granted to the client
     * @return a new, unsaved service client
     */
    public static ServiceClient create(String clientId, String secretHash,
                                      String description, Set<String> scopes,
                                      Set<String> tokenTypes) {
        ServiceClient c = new ServiceClient();
        c.setId(UUID.randomUUID());
        c.clientId = clientId;
        c.secretHash = secretHash;
        c.description = description;
        c.allowedScopes = new HashSet<>(scopes);
        c.allowedTokenTypes = new HashSet<>(tokenTypes);
        Instant now = Instant.now();
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        return c;
    }

    /**
     * Returns the public client identifier.
     *
     * <p>Safe to extend: callers overriding this should keep it a pure read of
     * {@link #clientId} so audit and serialization remain stable.
     *
     * @return the public client identifier.
     */
    public String getClientId() {
        return clientId;
    }

    /**
     * Returns the BCrypt hash of the shared secret.
     *
     * <p>Safe to extend: callers overriding this should not return the
     * plaintext secret and should keep the field {@link AuditExclude}d.
     *
     * @return the BCrypt hash of the shared secret.
     */
    public String getSecretHash() {
        return secretHash;
    }

    /**
     * Returns the immutable view of the allowed scopes.
     *
     * <p>Safe to extend: callers overriding this should preserve the
     * unmodifiable wrapper so callers cannot mutate the underlying collection.
     *
     * @return an unmodifiable view of the allowed scopes.
     */
    public Set<String> getAllowedScopes() {
        return Collections.unmodifiableSet(allowedScopes);
    }

    /**
     * Returns the immutable view of explicitly granted token types.
     *
     * @return the allowed token types
     */
    public Set<String> getAllowedTokenTypes() {
        return Collections.unmodifiableSet(allowedTokenTypes);
    }

    /**
     * Returns the free-form description shown to operators.
     *
     * @return the description, or {@code null} when none was given
     */
    public String getDescription() {
        return description;
    }
}

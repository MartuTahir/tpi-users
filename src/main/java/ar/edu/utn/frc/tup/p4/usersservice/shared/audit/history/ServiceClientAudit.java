package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * Snapshot of a {@code service_clients} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does. The secret hash is deliberately not mapped.
 */
@Entity
@Immutable
@Table(name = "service_clients_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class ServiceClientAudit extends AuditRecord {

    /** Public identifier of the service client. */
    @Column(name = "client_id")
    private String clientId;

    /** Free-text description. */
    @Column(name = "description")
    private String description;

    /** Instant the client was logically deleted, if it was. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected ServiceClientAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the public identifier of the service client.
     *
     * @return the client id
     */
    public String getClientId() {
        return clientId;
    }

    /**
     * Returns the description of the service client.
     *
     * @return the description, or {@code null} when there is none
     */
    public String getDescription() {
        return description;
    }

    /**
     * Returns when the client was logically deleted.
     *
     * @return the deletion instant, or {@code null} when the client was active
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only repository of an audit history table. It extends the bare
 * {@link Repository} marker on purpose: no save or delete method exists, so
 * the application cannot write history through it.
 *
 * @param <T> the audit record type
 */
@NoRepositoryBean
public interface AuditRecordRepository<T extends AuditRecord>
        extends Repository<T, Long>, JpaSpecificationExecutor<T> {

    /**
     * Finds one snapshot by its history version.
     *
     * @param version the history version
     * @return the snapshot, empty when it does not exist
     */
    Optional<T> findById(Long version);

    /**
     * Lists a page of snapshots.
     *
     * @param pageable the page request
     * @return the requested page
     */
    Page<T> findAll(Pageable pageable);

    /**
     * Lists every snapshot of one entity, oldest first.
     *
     * @param entityId the id of the audited entity
     * @return the snapshots in the order they were taken
     */
    List<T> findByEntityIdOrderByVersionAsc(UUID entityId);

    /**
     * Counts the snapshots in the table.
     *
     * @return the number of snapshots
     */
    long count();
}

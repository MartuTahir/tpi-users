package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent;
import org.springframework.data.repository.Repository;

import java.util.UUID;

/**
 * Persistence for the terms audit log. It extends the bare {@link Repository}, not
 * {@code JpaRepository}, on purpose: the log can be written and nothing else, so no update or
 * delete is even reachable from here. Reads go through the query service.
 */
@SuppressWarnings("PMD.CommentSize")
public interface TermsAuditEventRepository extends Repository<TermsAuditEvent, UUID> {

    /**
     * @param event the new row
     * @return the stored row
     */
    TermsAuditEvent save(TermsAuditEvent event);
}

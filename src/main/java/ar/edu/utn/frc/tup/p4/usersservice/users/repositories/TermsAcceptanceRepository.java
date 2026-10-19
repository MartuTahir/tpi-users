package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Persistence for the {@link TermsAcceptance} event log, newest first. */
public interface TermsAcceptanceRepository extends JpaRepository<TermsAcceptance, UUID> {

    /**
     * @param userId the user whose history is read
     * @param pageable paging parameters
     * @return a page of that user's ACCEPTED/REVOKED events, newest first
     */
    Page<TermsAcceptance> findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(UUID userId, Pageable pageable);
}

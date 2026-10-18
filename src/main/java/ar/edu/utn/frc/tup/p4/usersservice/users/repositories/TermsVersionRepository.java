package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link TermsVersion}, live rows only unless noted. */
public interface TermsVersionRepository extends JpaRepository<TermsVersion, UUID> {

    /**
     * @param id the version id
     * @return the matching live version, if any
     */
    Optional<TermsVersion> findByIdAndDeletedAtIsNull(UUID id);

    /**
     * @param versionCode the public version identifier
     * @return the matching live version, if any
     */
    Optional<TermsVersion> findByVersionCodeAndDeletedAtIsNull(String versionCode);

    /**
     * @param status the status to look up (callers pass ACTIVE or SCHEDULED)
     * @return the current version with that status, if any (there is at most one)
     */
    Optional<TermsVersion> findByStatusAndDeletedAtIsNull(TermsVersionStatus status);

    /**
     * RETIRED versions, newest first (DEC-T14): the public history.
     * @param status the status to list (callers pass RETIRED)
     * @param pageable paging parameters
     * @return a page of matching versions
     */
    Page<TermsVersion> findByStatusAndDeletedAtIsNullOrderByRetiredAtDesc(
            TermsVersionStatus status, Pageable pageable);

    /**
     * Locks the ACTIVE and/or SCHEDULED rows (there is at most one of each) so
     * that publishing a new version and checking the cooldown/double-SCHEDULED
     * invariants are atomic against a concurrent admin (scenario 7c).
     * @param statuses the statuses to lock, normally {@code [ACTIVE, SCHEDULED]}
     * @return the matching rows under lock
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from TermsVersion v where v.status in :statuses and v.deletedAt is null")
    List<TermsVersion> findByStatusInForUpdate(@Param("statuses") Collection<TermsVersionStatus> statuses);

    /**
     * @return every live version, newest first (ADMIN panel listing)
     */
    List<TermsVersion> findByDeletedAtIsNullOrderByCreatedAtDesc();

    /**
     * @param id the version id
     * @return the matching live version under lock, if any
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from TermsVersion v where v.id = :id and v.deletedAt is null")
    Optional<TermsVersion> findByIdForUpdate(@Param("id") UUID id);

    /**
     * DEC-T24 - the single most recently cancelled run, if any. {@code status
     * = DRAFT}: one later rescheduled and activated has nothing left to
     * explain - {@code TERMS_VERSION_PUBLISHED} already covers that.
     *
     * @param status the status to look up (callers pass DRAFT)
     * @return the live DRAFT with the newest {@code cancelledAt}, if any
     */
    Optional<TermsVersion> findFirstByStatusAndCancelledAtIsNotNullAndDeletedAtIsNullOrderByCancelledAtDesc(
            TermsVersionStatus status);
}

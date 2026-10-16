package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link TermsVersionSummary}. */
public interface TermsVersionSummaryRepository extends JpaRepository<TermsVersionSummary, UUID> {

    /**
     * @param termsVersionId the version to read
     * @return every summary of that version, any locale
     */
    List<TermsVersionSummary> findByTermsVersionId(UUID termsVersionId);

    /**
     * @param termsVersionId the version to read
     * @param locale the locale to read
     * @return the matching summary, if any
     */
    Optional<TermsVersionSummary> findByTermsVersionIdAndLocale(UUID termsVersionId, String locale);

    /**
     * Removes every summary of a version, so an edit can replace them wholesale.
     * @param termsVersionId the version whose summaries are removed
     */
    @Modifying
    @Query("delete from TermsVersionSummary s where s.termsVersionId = :termsVersionId")
    void deleteByTermsVersionId(@Param("termsVersionId") UUID termsVersionId);
}

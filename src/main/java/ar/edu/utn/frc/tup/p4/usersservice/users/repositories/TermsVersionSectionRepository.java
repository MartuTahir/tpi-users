package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSection;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link TermsVersionSection}. */
public interface TermsVersionSectionRepository extends JpaRepository<TermsVersionSection, UUID> {

    /**
     * @param termsVersionId the version to read
     * @return every section of that version, any role or locale
     */
    List<TermsVersionSection> findByTermsVersionId(UUID termsVersionId);

    /**
     * @param termsVersionId the version to read
     * @param role the role to read
     * @param locale the locale to read
     * @return the matching section, if any
     */
    Optional<TermsVersionSection> findByTermsVersionIdAndRoleAndLocale(
            UUID termsVersionId, Role role, String locale);

    /**
     * Removes every section of a version, so an edit can replace them wholesale.
     * @param termsVersionId the version whose sections are removed
     */
    @Modifying
    @Query("delete from TermsVersionSection s where s.termsVersionId = :termsVersionId")
    void deleteByTermsVersionId(@Param("termsVersionId") UUID termsVersionId);
}

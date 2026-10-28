package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Persistence for organization identity and brand settings. */
public interface OrganizationRepository extends JpaRepository<Organization, UUID> {

    /**
     * Looks up an organization by its public slug.
     * @param slug the organization slug.
     * @return the matching organization, or empty when the slug is unknown
     */
    Optional<Organization> findBySlug(String slug);

    /**
     * Locks an organization by its immutable slug during platform onboarding.
     * @param slug organization slug
     * @return the locked organization, or empty when the slug is unused
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select organization from Organization organization where organization.slug = :slug")
    Optional<Organization> findBySlugForUpdate(@Param("slug") String slug);

    /**
     * Looks up an active organization by its public slug.
     * @param slug the organization slug.
     * @param status the status used to filter requests.
     * @return the active organization, or empty when it is absent or inactive
     */
    Optional<Organization> findBySlugAndStatus(String slug, Organization.Status status);

    /**
     * Locks an organization while its platform onboarding is inspected or changed.
     * @param id organization identifier
     * @return the locked organization, or empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select organization from Organization organization where organization.id = :id")
    Optional<Organization> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Finds the organization whose initial administrator invitation was redeemed.
     * @param invitationId initial staff invitation identifier
     * @return the organization linked to that invitation, if any
     */
    Optional<Organization> findByInitialAdminInvitationId(UUID invitationId);

    /**
     * Counts other organizations that allow one exact email domain.
     * @param organizationId organization to exclude
     * @param domain normalized domain to count
     * @return number of other organizations allowing the domain
     */
    @Query("select count(distinct organization.id) from Organization organization "
            + "join organization.allowedEmailDomains allowedDomain "
            + "where organization.id <> :organizationId and allowedDomain = :domain")
    long countOtherOrganizationsAllowingDomain(@Param("organizationId") UUID organizationId,
                                               @Param("domain") String domain);
}

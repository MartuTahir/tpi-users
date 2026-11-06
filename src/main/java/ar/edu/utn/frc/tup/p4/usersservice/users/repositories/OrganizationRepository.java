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
     * Tells whether a name is taken, ignoring case and accents.
     * @param name the trimmed organization name
     * @return true when some organization has it
     */
    boolean existsByName(String name);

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
     * Reads, in one query, the trusted-devices maximum of a user's organization.
     * @param userId the user signing in
     * @return the organization's own value, or empty when there is none
     */
    @Query("select organization.trustedDevicesMax from Organization organization, User member "
            + "where member.id = :userId and organization.id = member.organizationId")
    Optional<Integer> findTrustedDevicesMaxByUserId(@Param("userId") UUID userId);

}

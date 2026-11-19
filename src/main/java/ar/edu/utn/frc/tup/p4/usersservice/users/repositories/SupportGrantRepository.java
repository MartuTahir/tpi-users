package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Persistence for temporary support grants. */
public interface SupportGrantRepository extends JpaRepository<SupportGrant, UUID> {

    /**
     * Locks a grant while it is issued or revoked.
     *
     * @param id grant identifier
     * @return the locked grant, if it exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.id = :id")
    Optional<SupportGrant> findByIdForUpdate(UUID id);

    /**
     * Locks a grant scoped to the authenticated platform person.
     *
     * @param id grant identifier
     * @param platformUserId authenticated platform account identifier
     * @return the locked owned grant, if it exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.id = :id and grant.platformUserId = :platformUserId")
    Optional<SupportGrant> findByIdAndPlatformUserIdForUpdate(UUID id, UUID platformUserId);

    /** Locks a currently bound grant for one actor, organization and browser SID.
     * @param platformUserId platform account receiving support access
     * @param organizationId granted organization
     * @param supportSessionId current support browser session
     * @return matching grant, if one exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.platformUserId = :platformUserId "
            + "and grant.organizationId = :organizationId and grant.supportSessionId = :supportSessionId")
    Optional<SupportGrant> findByPlatformUserIdAndOrganizationIdAndSupportSessionIdForUpdate(
            UUID platformUserId, UUID organizationId, UUID supportSessionId);

    /**
     * Locks grant history for one actor and organization before checking authority.
     * @param platformUserId platform actor
     * @param organizationId granted organization
     * @return grants newest first, including expired and revoked history
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.platformUserId = :platformUserId "
            + "and grant.organizationId = :organizationId order by grant.createdAt desc")
    List<SupportGrant> findAllByPlatformUserIdAndOrganizationIdForUpdate(UUID platformUserId,
                                                                         UUID organizationId);

    /** Locks the grant associated with the support SID being ended.
     * @param platformUserId platform account receiving support access
     * @param supportSessionId current support browser session
     * @return matching grant, if one exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.platformUserId = :platformUserId "
            + "and grant.supportSessionId = :supportSessionId")
    Optional<SupportGrant> findByPlatformUserIdAndSupportSessionIdForUpdate(
            UUID platformUserId, UUID supportSessionId);
}

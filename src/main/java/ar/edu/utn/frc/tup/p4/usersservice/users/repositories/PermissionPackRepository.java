package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccountKind;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for permission packs. A deleted pack is never returned. */
public interface PermissionPackRepository extends JpaRepository<PermissionPack, UUID> {

    /**
     * Looks a live pack up by id.
     *
     * @param id pack identifier
     * @return the pack, or empty when it is missing or deleted
     */
    Optional<PermissionPack> findByIdAndDeletedAtIsNull(UUID id);

    /**
     * Locks a live pack while it is edited, so two edits cannot interleave.
     *
     * @param id pack identifier
     * @return the locked pack, or empty when it is missing or deleted
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PermissionPack p where p.id = :id and p.deletedAt is null")
    Optional<PermissionPack> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Looks a system pack up by key.
     *
     * @param key the pack key, such as {@code ORG_ADMIN}
     * @return the system pack, or empty when it does not exist
     */
    Optional<PermissionPack> findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(String key);

    /**
     * Looks a pack of one organization up by key.
     *
     * @param organizationId the organization
     * @param key the pack key
     * @return the pack, or empty when the organization has none with that key
     */
    Optional<PermissionPack> findByOrganizationIdAndKeyAndDeletedAtIsNull(UUID organizationId, String key);

    /**
     * Finds the live pack currently selected for a role in one scope.
     *
     * @param organizationId organization id, null for platform scope
     * @param holderKind account kind
     * @param role role label
     * @return the selected default, if one exists
     */
    Optional<PermissionPack> findByOrganizationIdAndHolderKindAndDefaultForRoleAndDeletedAtIsNull(
            UUID organizationId, AccountKind holderKind, String role);

    /**
     * Locks the selected default while it is replaced.
     *
     * @param organizationId organization id, null for platform scope
     * @param holderKind account kind
     * @param role role label
     * @return the selected default, if one exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PermissionPack p where "
            + "((:organizationId is null and p.organizationId is null) or p.organizationId = :organizationId) "
            + "and p.holderKind = :holderKind and p.defaultForRole = :role and p.deletedAt is null")
    Optional<PermissionPack> findDefaultForRoleForUpdate(@Param("organizationId") UUID organizationId,
                                                          @Param("holderKind") AccountKind holderKind,
                                                          @Param("role") String role);

    /**
     * Lists live packs for one kind of account: matching system packs and its own.
     *
     * @param organizationId the organization
     * @param holderKind kind of account that may hold the packs
     * @return live packs of that scope
     */
    @Query("select p from PermissionPack p where p.deletedAt is null "
            + "and p.holderKind = :holderKind "
            + "and (p.organizationId is null or p.organizationId = :organizationId) order by p.key")
    List<PermissionPack> findVisibleTo(@Param("organizationId") UUID organizationId,
                                       @Param("holderKind") AccountKind holderKind);

    /**
     * Lists the live packs with the given ids.
     *
     * @param ids pack identifiers
     * @return the live packs among them
     */
    List<PermissionPack> findByIdInAndDeletedAtIsNull(Collection<UUID> ids);
}

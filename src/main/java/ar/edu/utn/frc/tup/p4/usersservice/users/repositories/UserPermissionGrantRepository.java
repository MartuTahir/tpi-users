package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for permissions added to or denied to one account. */
public interface UserPermissionGrantRepository extends JpaRepository<UserPermissionGrant, UserPermissionGrant.Key> {

    /**
     * Lists the added and denied permissions of an account.
     *
     * @param userId the account
     * @return its grants
     */
    List<UserPermissionGrant> findByUserId(UUID userId);

    /**
     * Looks one grant up.
     *
     * @param userId the account
     * @param permissionCode the permission
     * @return the grant, or empty when the account has none for it
     */
    Optional<UserPermissionGrant> findByUserIdAndPermissionCode(UUID userId, String permissionCode);
}

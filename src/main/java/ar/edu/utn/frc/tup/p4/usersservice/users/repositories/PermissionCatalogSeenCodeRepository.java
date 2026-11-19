package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Set;

/** Persistence of the (system pack, permission) pairs already seen by the startup reconciliation. */
@SuppressWarnings("PMD.CommentSize")
public interface PermissionCatalogSeenCodeRepository
        extends JpaRepository<PermissionCatalogSeenCode, PermissionCatalogSeenCode.Key> {

    /**
     * Lists the permissions already seen for one system pack.
     *
     * @param packKey key of the system pack
     * @return the codes, empty when the pack was never reconciled
     */
    @Query("select s.permissionCode from PermissionCatalogSeenCode s where s.packKey = :packKey")
    Set<String> findCodesByPackKey(@Param("packKey") String packKey);
}

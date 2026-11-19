package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationPackOverride;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * The repositories the permission services share, so they are injected as one.
 *
 * @param users accounts
 * @param packs packs
 * @param assignments packs given to accounts
 * @param grants permissions added or denied one by one
 * @param overrides what each organization gives a system pack instead of the factory permissions
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Component
public record PermissionStore(UserRepository users, PermissionPackRepository packs,
                              UserPackAssignmentRepository assignments, UserPermissionGrantRepository grants,
                              OrganizationPackOverrideRepository overrides) {

    /**
     * Reads the permissions a pack gives the holders of an organization: the organization's override when it
     * customized this system pack, the pack's own permissions otherwise.
     *
     * @param pack the pack
     * @param organizationId the organization of the holder, null for a platform account
     * @return the permissions in force for that organization
     */
    public Set<String> permissionsOf(PermissionPack pack, UUID organizationId) {
        if (organizationId == null || pack.getKind() != PermissionPack.Kind.SYSTEM) {
            return pack.getPermissions();
        }
        return overrides.findByOrganizationIdAndPackId(organizationId, pack.getId())
                .map(OrganizationPackOverride::getPermissions).orElse(pack.getPermissions());
    }
}

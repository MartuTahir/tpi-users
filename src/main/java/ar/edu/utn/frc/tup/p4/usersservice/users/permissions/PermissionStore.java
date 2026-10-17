package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

/**
 * The repositories the permission services share, so they are injected as one.
 *
 * @param users accounts
 * @param packs packs
 * @param assignments packs given to accounts
 * @param grants permissions added or denied one by one
 */
@Component
public record PermissionStore(UserRepository users, PermissionPackRepository packs,
                              UserPackAssignmentRepository assignments, UserPermissionGrantRepository grants) {
}

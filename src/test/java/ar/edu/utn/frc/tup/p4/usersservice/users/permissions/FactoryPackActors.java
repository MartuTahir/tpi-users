package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Gives unit tests the permissions the factory pack of each account's role grants. */
public final class FactoryPackActors {

    private FactoryPackActors() { }

    /**
     * Builds the permission reader over accounts that hold only their role's factory pack.
     *
     * @param roles the role of an account, empty when the account does not exist
     * @return the reader
     */
    public static ActorPermissions of(Function<UUID, Optional<Role>> roles) {
        EffectivePermissionService effective = mock(EffectivePermissionService.class);
        when(effective.snapshot(any(UUID.class))).thenAnswer(call -> {
            UUID id = call.getArgument(0);
            return roles.apply(id).map(role -> new EffectivePermissionService.Snapshot(id, null, 1,
                    FactoryPack.forRole(role.name()).permissions()));
        });
        return new ActorPermissions(effective);
    }
}

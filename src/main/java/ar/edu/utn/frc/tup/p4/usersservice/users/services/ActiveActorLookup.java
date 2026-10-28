package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Loads an active persisted actor for service data and organization rules. */
@Component
public class ActiveActorLookup {
    /** Authoritative actor records and soft-deletion state. */
    private final UserRepository users;

    /** @param userRepository persisted actors and soft-deletion state */
    public ActiveActorLookup(UserRepository userRepository) {
        users = userRepository;
    }

    /**
     * Returns the active persisted actor; permissions are checked by the caller.
     * @param actorId caller identity
     * @return active persisted actor, reusable without a second lookup
     */
    public User requireActiveActor(UUID actorId) {
        return users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Database-backed ADMIN/GESTOR policy, also enforced for non-HTTP service callers. */
@Component
public class ReviewerAuthorization {
    /** Authoritative actors; gateway roles cannot override this policy. */
    private final UserRepository users;

    /** @param userRepository persisted actors and soft-deletion state */
    public ReviewerAuthorization(UserRepository userRepository) {
        users = userRepository;
    }

    /**
     * Complements {@code @PreAuthorize}; overrides must retain this check.
     * @param actorId caller identity
     * @return the active persisted actor, reusable without a second lookup
     */
    public User requireReviewer(UUID actorId) {
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.GESTOR) {
            throw ApiException.accessDenied();
        }
        return actor;
    }
}

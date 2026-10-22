package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Bounded account discovery used only after Notes administrator authorization. */
public interface NotesAuthorRepository extends Repository<User, UUID> {
    /** @param owner own note is managed separately
     * @param role optional author role
     * @param after exclusive account cursor
     * @param limit maximum inspected accounts, including one lookahead
     * @return eligible accounts in stable cursor order
     */
    @Query("select u from User u where u.deletedAt is null and u.accountStatus = ACTIVE"
            + " and u.id <> :owner and (:role is null or u.role = :role)"
            + " and (:after is null or u.id > :after) order by u.id")
    List<User> findCandidates(@Param("owner") UUID owner, @Param("role") Role role,
                              @Param("after") UUID after, Limit limit);
}

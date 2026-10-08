package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link User} accounts, active rows only unless noted. */
public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Active account by email, for login and duplicate-email checks.
     * @param email the email to look up
     * @return the matching active account, if any
     */
    Optional<User> findByEmailAndDeletedAtIsNull(String email);

    /**
     * Batch lookup of active accounts through the indexed generated column.
     *
     * @param emails non-empty collection of normalized emails
     * @return active accounts matching any of the supplied emails
     */
    @Query(value = "select * from users where active_email in (:emails)", nativeQuery = true)
    List<User> findByActiveEmailIn(@Param("emails") Collection<String> emails);

    /**
     * Duplicate-legajo check for registration (DEC-50). The key is unique
     * across the whole history, not only active rows: uq_users_legajo is the
     * guard when two registrations race.
     * @param legajo the student number to look up
     * @return whether any account already holds that legajo
     */
    boolean existsByLegajo(String legajo);

    /**
     * @param id the account id to look up
     * @return the matching active account, if any
     */
    Optional<User> findByIdAndDeletedAtIsNull(UUID id);

    /**
     * Active accounts, newest first. Named query: avoids Spring Data's
     * count-then-paged method detection.
     * @return active accounts ordered by creation date, newest first
     */
    List<User> findByDeletedAtIsNullOrderByCreatedAtDesc();

    /**
     * Active accounts restricted to the given roles, newest first. Used to
     * scope the GESTOR directory.
     * @param roles the roles to include
     * @return matching active accounts, newest first
     */
    List<User> findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List<Role> roles);

    /**
     * @param role the role to count
     * @return count of active accounts with this role
     */
    long countByRoleAndDeletedAtIsNull(Role role);

    /**
     * Locks active accounts with {@code role} (DEC-20 rule 5) so a concurrent
     * deactivation cannot leave the platform without an ADMIN. Returns ids,
     * not a {@code count(...)}: Hibernate silently drops {@code FOR UPDATE}
     * on an aggregate query, which once let two deactivations both proceed.
     * @param role the role to count and lock
     * @return the ids of the active accounts under lock
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.id from User u where u.role = :role and u.deletedAt is null")
    List<UUID> lockActive(@Param("role") Role role);

    /**
     * The next batch of active accounts with the role and status, oldest first, after a
     * position given by (creation time, id) of the last account already seen. Used by the
     * PENDING_COURSE reconciler. It is keyed on that position and not on an offset, so
     * accounts that leave the set while a scan is running (they get activated) do not
     * shift the following batches and make the scan skip anyone.
     * @param role the role to include
     * @param status the account status to include
     * @param afterCreatedAt creation time of the last account seen, or null to start
     * @param afterId id of the last account seen, or null to start
     * @param limit maximum number of accounts to return
     * @return the matching accounts after that position, oldest first
     */
    @Query("""
            select u from User u
            where u.role = :role and u.accountStatus = :status and u.deletedAt is null
              and (:afterId is null or u.createdAt > :afterCreatedAt
                   or (u.createdAt = :afterCreatedAt and u.id > :afterId))
            order by u.createdAt, u.id
            """)
    List<User> findActiveByRoleAndStatusAfter(Role role, AccountStatus status,
            Instant afterCreatedAt, UUID afterId, Limit limit);
}

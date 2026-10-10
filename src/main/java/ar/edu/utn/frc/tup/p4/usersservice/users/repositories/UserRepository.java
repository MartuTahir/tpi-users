package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
// The cursor query documents one @param per filter and cursor argument, which
// takes more than the six comment lines PMD allows.
@SuppressWarnings("PMD.CommentSize")
public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Active account by email, for login and duplicate-email checks.
     * @param email the email to look up
     * @return the matching active account, if any
     */
    Optional<User> findByEmailAndDeletedAtIsNull(String email);

    /**
     * Every row that ever used one of these e-mails, NO deleted-at filter:
     * deactivated accounts must be seen (SKIPPED, not invisible) and callers
     * keep the newest row per e-mail; batches arrive normalized.
     * @param emails the normalized e-mails to look up
     * @return the matching rows, deactivated ones included
     */
    List<User> findByEmailIn(Collection<String> emails);

    /**
     * Active account that already stores this backup address, verified or not.
     *
     * @param secondaryEmail the normalized backup address
     * @return the matching active account, if any
     */
    Optional<User> findBySecondaryEmailAndDeletedAtIsNull(String secondaryEmail);

    /**
     * Whether another active account already uses the address, as its login
     * or its backup.
     *
     * @param email the normalized address
     * @param userId the account allowed to keep that address
     * @return true when some other active account already holds it
     */
    default boolean takenBySomeoneElse(String email, UUID userId) {
        return findBySecondaryEmailAndDeletedAtIsNull(email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent()
                || findByEmailAndDeletedAtIsNull(email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent();
    }

    /**
     * Active account that has this Google account linked.
     *
     * @param googleSub Google's stable id for the account
     * @return the matching active account, if any
     */
    Optional<User> findByGoogleSubAndDeletedAtIsNull(String googleSub);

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
     * Next batch of active accounts after a (creation time, id) cursor, oldest
     * first: a cursor, not an offset, so rows leaving the set do not shift it.
     * @param role the role to include
     * @param status the account status to include
     * @param afterCreatedAt creation time of the last one seen, or null to start
     * @param afterId id of the last one seen, or null to start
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

    /**
     * Directory search over non-deleted accounts in ACTIVE status. The pattern
     * is a prefix, already escaped by the caller with a backslash. Order is
     * total (last names, first names, id) so pages never overlap or skip.
     * @param prefix the escaped {@code like} pattern, ending in {@code %}
     * @param pageable the zero-based page request, unsorted
     * @return the matching page
     */
    @Query(value = """
            select * from users
            where deleted_at is null and account_status = 'ACTIVE'
              and (first_names like :prefix or last_names like :prefix
                   or legajo like :prefix or active_email like :prefix)
            order by last_names, first_names, id
            """,
            countQuery = """
            select count(*) from users
            where deleted_at is null and account_status = 'ACTIVE'
              and (first_names like :prefix or last_names like :prefix
                   or legajo like :prefix or active_email like :prefix)
            """,
            nativeQuery = true)
    Page<User> searchActiveByPrefix(@Param("prefix") String prefix, Pageable pageable);

    /**
     * Non-deleted accounts among the given ids, in any account status.
     * @param ids the ids to resolve
     * @return the accounts found
     */
    List<User> findByIdInAndDeletedAtIsNull(Collection<UUID> ids);
}

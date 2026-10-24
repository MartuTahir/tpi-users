package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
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
// Organization-scoped JPQL queries intentionally share one named parameter.
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    /**
     * Serializes recovery against account changes and other recovery operations.
     * @param userId target account
     * @return the eligible administrator, locked until transaction completion
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId and u.role = ADMIN"
            + " and u.accountStatus = ACTIVE and u.deletedAt is null")
    Optional<User> lockEmergencyAdministrator(@Param("userId") UUID userId);

    /**
     * Tells, without locking, whether an account holds the ADMIN role, whatever its state.
     * @param userId target account
     * @return whether the account exists with the ADMIN role
     */
    @Query("select count(u) > 0 from User u where u.id = :userId and u.role = ADMIN")
    boolean hasAdministratorRole(@Param("userId") UUID userId);

    /**
     * Resolves security-alert recipients without exposing account entities to auth.
     * @param userId recovered account to exclude
     * @param organizationId organization scope, or null for platform accounts
     * @return other eligible administrator accounts in that namespace
     */
    @Query("select u from User u where u.id <> :userId and u.role = ADMIN"
            + " and u.accountStatus = ACTIVE and u.deletedAt is null"
            + " and ((:organizationId is null and u.organizationId is null)"
            + " or u.organizationId = :organizationId) order by u.id")
    List<User> emergencyAlertRecipients(@Param("userId") UUID userId,
                                        @Param("organizationId") UUID organizationId);

    /**
     * Staff chat contacts (DEC-57): other active administrators, by name.
     * @param callerId account to exclude (the caller)
     * @param organizationId organization of the caller, or null for platform accounts
     * @return active ADMINs of that namespace except the caller, ordered by last, first names, id
     */
    @Query("select u from User u where u.id <> :callerId and u.role = ADMIN"
            + " and u.accountStatus = ACTIVE and u.deletedAt is null"
            + " and ((:organizationId is null and u.organizationId is null)"
            + " or u.organizationId = :organizationId)"
            + " order by u.lastNames, u.firstNames, u.id")
    List<User> adminContacts(@Param("callerId") UUID callerId, @Param("organizationId") UUID organizationId);

    /**
     * Active account by email, for login and duplicate-email checks.
     * @param email the email to look up
     * @return the matching active account, if any
     * @param organizationId the organization identifier that scopes the operation.
     */
    Optional<User> findByOrganizationIdAndEmailAndDeletedAtIsNull(UUID organizationId, String email);

    /**
     * Every row that ever used one of these e-mails, NO deleted-at filter:
     * deactivated accounts must be seen (SKIPPED, not invisible) and callers
     * keep the newest row per e-mail; batches arrive normalized.
     * @param emails the normalized e-mails to look up
     * @return the matching rows, deactivated ones included
     * @param organizationId the organization identifier that scopes the operation.
     */
    List<User> findByOrganizationIdAndEmailIn(UUID organizationId, Collection<String> emails);

    /**
     * Active account that already stores this backup address, verified or not.
     *
     * @param secondaryEmail the normalized backup address
     * @return the matching active account, if any
     * @param organizationId the organization identifier that scopes the operation.
     */
    Optional<User> findByOrganizationIdAndSecondaryEmailAndDeletedAtIsNull(UUID organizationId,
                                                                           String secondaryEmail);

    /**
     * Whether another active account already uses the address, as its login
     * or its backup.
     *
     * @param email the normalized address
     * @param userId the account allowed to keep that address
     * @return true when some other active account already holds it
     * @param organizationId the organization identifier that scopes the operation.
     */
    default boolean takenBySomeoneElse(UUID organizationId, String email, UUID userId) {
        return findByOrganizationIdAndSecondaryEmailAndDeletedAtIsNull(organizationId, email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent()
                || findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent();
    }

    /**
     * Active account that has this Google account linked.
     *
     * @param googleSub Google's stable id for the account
     * @return the matching active account, if any
     * @param organizationId the organization identifier that scopes the operation.
     */
    Optional<User> findByOrganizationIdAndGoogleSubAndDeletedAtIsNull(UUID organizationId, String googleSub);

    /**
     * Batch lookup of active accounts through the indexed generated column.
     *
     * @param emails non-empty collection of normalized emails
     * @return active accounts matching any of the supplied emails
     * @param organizationId the organization identifier that scopes the operation.
     */
    @SuppressWarnings("PMD.AvoidDuplicateLiterals")
    @Query("select u from User u where u.activeEmail in :emails "
            + "and ((:organizationId is null and u.organizationId is null) "
            + "or u.organizationId = :organizationId)")
    List<User> findByActiveEmailIn(@Param("organizationId") UUID organizationId,
                                   @Param("emails") Collection<String> emails);

    /**
     * Duplicate-legajo check for registration (DEC-50). The key is unique
     * within the organization's whole history, not only active rows; the
     * organization and platform unique indexes guard concurrent registrations.
     * @param organizationId the account organization, or null for platform
     * @param legajo the student number to look up
     * @return whether any account already holds that legajo
     */
    boolean existsByOrganizationIdAndLegajo(UUID organizationId, String legajo);

    /**
     * @param id the account id to look up
     * @return the matching active account, if any
     */
    Optional<User> findByIdAndDeletedAtIsNull(UUID id);

    /**
     * Non-deleted account in one organization namespace.
     * @param organizationId the organization context
     * @param id the account identifier
     * @return the account only when it belongs to the requested organization
     */
    Optional<User> findByOrganizationIdAndIdAndDeletedAtIsNull(UUID organizationId, UUID id);

    /**
     * Non-deleted accounts among the given ids, restricted to one organization.
     * @param organizationId the organization context
     * @param ids the account identifiers to resolve
     * @return matching accounts in the requested organization
     */
    List<User> findByOrganizationIdAndIdInAndDeletedAtIsNull(UUID organizationId, Collection<UUID> ids);

    /**
     * Active accounts, newest first. Named query: avoids Spring Data's
     * count-then-paged method detection.
     * @return active accounts ordered by creation date, newest first
     */
    List<User> findByDeletedAtIsNullOrderByCreatedAtDesc();

    /**
     * Active accounts in one organization, newest first.
     * @param organizationId organization scope, or null for platform accounts
     * @return active accounts in that namespace
     */
    List<User> findByOrganizationIdAndDeletedAtIsNullOrderByCreatedAtDesc(UUID organizationId);

    /**
     * Active accounts restricted to the given roles, newest first. Used to
     * scope the GESTOR directory.
     * @param roles the roles to include
     * @return matching active accounts, newest first
     */
    List<User> findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List<Role> roles);

    /**
     * Active accounts of selected roles in one organization, newest first.
     * @param organizationId organization scope, or null for platform accounts
     * @param roles roles to include
     * @return matching active accounts in that namespace
     */
    List<User> findByOrganizationIdAndRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(
            UUID organizationId, List<Role> roles);

    /** Search a permitted organization account directory page by name, e-mail, or legajo.
     * @param organizationId the trusted organization context
     * @param roles roles visible to this actor
     * @param query trimmed search term, or null for all accounts
     * @param pageable page index, size and stable ordering
     * @return matching non-deleted accounts
     */
    @Query("""
            select u from User u
            where u.organizationId = :organizationId and u.deletedAt is null and u.role in :roles
            and (:query is null
                or lower(u.firstNames) like lower(concat('%', :query, '%'))
                or lower(u.lastNames) like lower(concat('%', :query, '%'))
                or lower(u.email) like lower(concat('%', :query, '%'))
                or lower(u.legajo) like lower(concat('%', :query, '%')))
            """)
    Page<User> searchOrganizationDirectory(@Param("organizationId") UUID organizationId,
                                           @Param("roles") Collection<Role> roles,
                                           @Param("query") String query,
                                           Pageable pageable);

    /** Search platform accounts by name or e-mail without crossing into organizations.
     * @param query trimmed search term, or null for all platform accounts
     * @param pageable page index, size and stable ordering
     * @return matching non-deleted platform accounts
     */
    @Query("""
            select u from User u
            where u.organizationId is null and u.deletedAt is null
            and (:query is null
                or lower(u.firstNames) like lower(concat('%', :query, '%'))
                or lower(u.lastNames) like lower(concat('%', :query, '%'))
                or lower(u.email) like lower(concat('%', :query, '%')))
            """)
    Page<User> searchPlatformDirectory(@Param("query") String query, Pageable pageable);

    /** Platform accounts visible to platform account administration.
     * @param pageable pagination and stable sort
     * @return one page of non-deleted platform accounts
     */
    Page<User> findByOrganizationIdIsNullAndDeletedAtIsNull(Pageable pageable);

    /** Locks all non-deleted platform accounts while the final super-admin is protected.
     * @return locked platform accounts
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from User user where user.organizationId is null and user.deletedAt is null order by user.id")
    List<User> lockPlatformAccounts();

    /**
     * @param role the role to count
     * @return count of active accounts with this role
     */
    long countByRoleAndDeletedAtIsNull(Role role);

    /**
     * Counts active accounts in the platform namespace only.
     *
     * @param role account role to count
     * @return number of active platform accounts with that role
     */
    long countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role role);

    /**
     * Counts active accounts of one role in an organization namespace.
     *
     * @param organizationId organization to count
     * @param role account role to count
     * @return number of active accounts with that role in the organization
     */
    long countByOrganizationIdAndRoleAndDeletedAtIsNull(UUID organizationId, Role role);

    /**
     * Reads primary email addresses only for active accounts in one organization.
     * @param organizationId organization scope
     * @param accountStatus lifecycle status to include
     * @return primary email addresses, without account identity fields
     */
    @Query("select user.email from User user where user.organizationId = :organizationId "
            + "and user.accountStatus = :accountStatus and user.deletedAt is null")
    List<String> findActiveEmailsByOrganizationId(@Param("organizationId") UUID organizationId,
                                                  @Param("accountStatus") AccountStatus accountStatus);

    /**
     * Finds active account identifiers that belong to an organization.
     *
     * @param orgId organization to list
     * @return active account identifiers in that organization
     */
    @Query("select u.id from User u where u.organizationId = :orgId and u.deletedAt is null")
    List<UUID> findActiveIdsByOrganizationId(@Param("orgId") UUID orgId);

    /**
     * Locks active accounts with {@code role} (DEC-20 rule 5) so a concurrent
     * deactivation cannot leave the platform without an ADMIN. Returns ids,
     * not a {@code count(...)}: Hibernate silently drops {@code FOR UPDATE}
     * on an aggregate query, which once let two deactivations both proceed.
     * @param role the role to count and lock
     * @return the ids of the active accounts under lock
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.id from User u where u.role = :role and u.organizationId is null and u.deletedAt is null")
    List<UUID> lockActive(@Param("role") Role role);

    /**
     * Locks active accounts of one role inside an organization before a write.
     * @param organizationId organization scope
     * @param role the role to count and lock
     * @return the ids of the active accounts under lock
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.id from User u where u.organizationId = :organizationId "
            + "and u.role = :role and u.deletedAt is null")
    List<UUID> lockActiveForOrganization(@Param("organizationId") UUID organizationId,
                                         @Param("role") Role role);

    /**
     * Next batch of active accounts after a (creation time, id) cursor, oldest
     * first: a cursor, not an offset, so rows leaving the set do not shift it.
     * Next batch of active accounts the reconciler has not given up on, after a
     * (creation time, id) cursor, oldest first: a cursor, not an offset, so rows
     * leaving the set do not shift it.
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
              and u.reconcileGivenUpAt is null
              and (:afterId is null or u.createdAt > :afterCreatedAt
                   or (u.createdAt = :afterCreatedAt and u.id > :afterId))
            order by u.createdAt, u.id
            """)
    List<User> findReconcilableByRoleAndStatusAfter(Role role, AccountStatus status,
            Instant afterCreatedAt, UUID afterId, Limit limit);

    /**
     * Directory search over non-deleted accounts in ACTIVE status. Every word
     * (up to four, an unused one is empty and matches anything) must be a prefix
     * of a first or last name or of one of their words; or the whole term is a
     * prefix of the legajo or the e-mail. Terms arrive escaped by the caller with
     * a backslash. Order is total (last names, first names, id) so pages never
     * overlap or skip.
     * @param whole the escaped whole term, matched against legajo and e-mail
     * @param w1 first escaped word
     * @param w2 second escaped word, or empty
     * @param w3 third escaped word, or empty
     * @param w4 fourth escaped word, or empty
     * @param pageable the zero-based page request, unsorted
     * @return the matching page
     * @param organizationId the organization identifier that scopes the operation.
     */
    @Query(value = """
            select users.*, active_email as activeEmail from users
            where deleted_at is null and account_status = 'ACTIVE'
            and ((:organizationId is null and organization_id is null) or organization_id = :organizationId)
            and (
                   ((first_names like concat(:w1, '%')
                       or last_names like concat(:w1, '%')
                       or first_names like concat('% ', :w1, '%')
                       or last_names like concat('% ', :w1, '%'))
                    and (first_names like concat(:w2, '%')
                        or last_names like concat(:w2, '%')
                        or first_names like concat('% ', :w2, '%')
                        or last_names like concat('% ', :w2, '%'))
                    and (first_names like concat(:w3, '%')
                        or last_names like concat(:w3, '%')
                        or first_names like concat('% ', :w3, '%')
                        or last_names like concat('% ', :w3, '%'))
                    and (first_names like concat(:w4, '%')
                        or last_names like concat(:w4, '%')
                        or first_names like concat('% ', :w4, '%')
                        or last_names like concat('% ', :w4, '%')))
                   or legajo like concat(:whole, '%') or active_email like concat(:whole, '%'))
            order by last_names, first_names, id
            """,
            countQuery = """
            select count(*) from users
            where deleted_at is null and account_status = 'ACTIVE'
            and ((:organizationId is null and organization_id is null) or organization_id = :organizationId)
            and (
                   ((first_names like concat(:w1, '%')
                       or last_names like concat(:w1, '%')
                       or first_names like concat('% ', :w1, '%')
                       or last_names like concat('% ', :w1, '%'))
                    and (first_names like concat(:w2, '%')
                        or last_names like concat(:w2, '%')
                        or first_names like concat('% ', :w2, '%')
                        or last_names like concat('% ', :w2, '%'))
                    and (first_names like concat(:w3, '%')
                        or last_names like concat(:w3, '%')
                        or first_names like concat('% ', :w3, '%')
                        or last_names like concat('% ', :w3, '%'))
                    and (first_names like concat(:w4, '%')
                        or last_names like concat(:w4, '%')
                        or first_names like concat('% ', :w4, '%')
                        or last_names like concat('% ', :w4, '%')))
                   or legajo like concat(:whole, '%') or active_email like concat(:whole, '%'))
            """,
            nativeQuery = true)
    Page<User> searchActive(@Param("organizationId") String organizationId,
            @Param("whole") String whole, @Param("w1") String w1, @Param("w2") String w2,
            @Param("w3") String w3, @Param("w4") String w4, Pageable pageable);

    /**
     * Id and organization of every ACTIVE, non-deleted account, any role - the
     * base list a mass-notification fan-out (DEC-T15) needs. Ordered by id for
     * stable pagination across calls, same idiom as {@link #emergencyAlertRecipients}.
     *
     * @param pageable paging parameters
     * @return a page of accounts
     */
    @Query(value = "select u.id as id, u.organizationId as organizationId from User u "
            + "where u.accountStatus = ACTIVE and u.deletedAt is null order by u.id",
            countQuery = "select count(u) from User u where u.accountStatus = ACTIVE and u.deletedAt is null")
    Page<ActiveAccountRow> findActiveAccounts(Pageable pageable);

    /**
     * Same as {@link #findActiveAccounts}, limited to one organization.
     *
     * @param organizationId organization to list
     * @param pageable paging parameters
     * @return a page of accounts of that organization
     */
    @Query(value = "select u.id as id, u.organizationId as organizationId from User u "
            + "where u.organizationId = :organizationId and u.accountStatus = ACTIVE and u.deletedAt is null "
            + "order by u.id",
            countQuery = "select count(u) from User u where u.organizationId = :organizationId "
                    + "and u.accountStatus = ACTIVE and u.deletedAt is null")
    Page<ActiveAccountRow> findActiveAccountsByOrganizationId(@Param("organizationId") UUID organizationId,
                                                              Pageable pageable);

    /**
     * Non-deleted accounts among the given ids, in any account status.
     * @param ids the ids to resolve
     * @return the accounts found
     */
    List<User> findByIdInAndDeletedAtIsNull(Collection<UUID> ids);

    /**
     * Accounts that pre-accepted the given version (DEC-T01) ahead of its
     * effective date, now due for promotion into {@code acceptedTermsVersion}.
     * @param versionCode the version code that just went ACTIVE
     * @return the matching non-deleted accounts
     */
    List<User> findByPreAcceptedTermsVersionAndDeletedAtIsNull(String versionCode);

    /**
     * Accounts that were told about a scheduled version (DEC-T24): they either
     * dismissed its advance notice or pre-accepted it, so a cancellation is
     * news to them. Everyone else never heard of the launch.
     * @param versionCode the version code of the launch that was cancelled
     * @return the matching non-deleted accounts
     */
    @Query("select u from User u where u.deletedAt is null"
            + " and (u.termsLastSeenVersion = :versionCode or u.preAcceptedTermsVersion = :versionCode)")
    List<User> findNotifiedOfScheduledTermsVersion(@Param("versionCode") String versionCode);

    /**
     * Accounts that dismissed the non-blocking notice of the given version.
     * @param versionCode the version code whose dismissal is looked up
     * @return the matching non-deleted accounts
     */
    List<User> findByTermsLastSeenVersionAndDeletedAtIsNull(String versionCode);

    /**
     * Accounts with a pending cancellation notice for the given version (DEC-T24).
     * @param versionCode the version code the notice is about
     * @return the matching non-deleted accounts
     */
    List<User> findByCancelledTermsNoticeVersionAndDeletedAtIsNull(String versionCode);

    /**
     * Active admins and managers, with one preference flag when a row exists.
     * Reviewers are restricted to the request's organization, including the platform namespace.
     * @param organizationId organization owning the request, null for platform scope
     * A missing flag is null and means the notice stays on.
     * @param roles the roles allowed to review a request
     * @param key the preference that can turn the notice off
     * @return one row per active reviewer
     */
    @Query("""
            select u.id as userId, u.email as email, p.enabled as enabled
            from User u
            left join NotificationPreference p
                on p.userId = u.id and p.preferenceKey = :key
            where u.deletedAt is null and u.role in :roles
              and ((:organizationId is null and u.organizationId is null)
                   or u.organizationId = :organizationId)
            """)
    List<ReviewerNotice> findActiveReviewersWithPreference(@Param("organizationId") UUID organizationId,
                                                            @Param("roles") Collection<Role> roles,
                                                            @Param("key") PreferenceKey key);

    /**
     * One reviewer and whether they stored the preference.
     */
    interface ReviewerNotice {

        /** @return the reviewer account id */
        UUID getUserId();

        /** @return the reviewer mailbox */
        String getEmail();

        /** @return the stored flag, or null when the person never chose */
        Boolean getEnabled();
    }
}

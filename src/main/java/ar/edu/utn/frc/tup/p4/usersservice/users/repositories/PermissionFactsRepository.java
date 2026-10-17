package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Scalar reads for the rule that keeps an administrator. They return values,
 * never managed entities, so a transaction that waited for the organization
 * lock reads what others committed meanwhile and not what it cached before.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
public interface PermissionFactsRepository extends Repository<User, UUID> {

    /** What the administrator rule needs to know about an account. */
    interface AccountFacts {

        /** @return the account */
        UUID getId();

        /** @return its status */
        AccountStatus getAccountStatus();

        /** @return when it was deleted, null while it lives */
        Instant getDeletedAt();

        /** @return its organization */
        UUID getOrganizationId();
    }

    /** A denial of one permission to one account. */
    interface DenialFacts {

        /** @return the account */
        UUID getUserId();

        /** @return the denied permission */
        String getPermissionCode();
    }

    /**
     * Reads the facts of some accounts straight from the database.
     *
     * @param ids the accounts
     * @return one row per account found
     */
    @Query("select u.id as id, u.accountStatus as accountStatus, u.deletedAt as deletedAt, "
            + "u.organizationId as organizationId from User u where u.id in :ids")
    List<AccountFacts> factsOf(@Param("ids") Collection<UUID> ids);

    /**
     * Finds the organization a platform account is in support of right now: a grant that is
     * neither revoked nor expired and has a live support session.
     *
     * @param userId the platform account
     * @param now the current instant
     * @return organizations, the most recently granted first
     */
    @Query("select g.organizationId from SupportGrant g where g.platformUserId = :userId and g.revokedAt is null "
            + "and g.expiresAt > :now and g.supportSessionUntil > :now order by g.createdAt desc")
    List<UUID> supportOrganizations(@Param("userId") UUID userId, @Param("now") Instant now);

    /**
     * Reads the denials of some accounts straight from the database.
     *
     * @param ids the accounts
     * @param effect the effect to read, DENY
     * @return one row per denial
     */
    @Query("select g.userId as userId, g.permissionCode as permissionCode from UserPermissionGrant g "
            + "where g.userId in :ids and g.effect = :effect")
    List<DenialFacts> denialsOf(@Param("ids") Collection<UUID> ids,
                                @Param("effect") UserPermissionGrant.Effect effect);
}

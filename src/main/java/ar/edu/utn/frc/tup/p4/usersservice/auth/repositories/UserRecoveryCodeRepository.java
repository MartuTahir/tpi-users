package ar.edu.utn.frc.tup.p4.usersservice.auth.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserRecoveryCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Persistence access for recovery codes.
 */
// Javadoc kept whole: the atomicity note and the @param lines exceed six.
@SuppressWarnings("PMD.CommentSize")
public interface UserRecoveryCodeRepository extends JpaRepository<UserRecoveryCode, UUID> {

    /**
     * Counts the codes a user can still use.
     *
     * @param userId the user
     * @return how many are unused
     */
    long countByUserIdAndUsedAtIsNull(UUID userId);

    /**
     * Consumes one code. One statement: of two concurrent requests with the
     * same code exactly one gets a row back.
     *
     * @param userId the user
     * @param codeHash the hash of the normalised code
     * @param now the instant of the use
     * @return 1 when the code existed and was unused, 0 otherwise
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("update UserRecoveryCode c set c.usedAt = :now, c.updatedAt = :now "
            + "where c.userId = :userId and c.codeHash = :codeHash and c.usedAt is null")
    int consume(@Param("userId") UUID userId, @Param("codeHash") String codeHash, @Param("now") Instant now);

    /**
     * Retires every unused code of a user, as regenerating the set or
     * disabling TOTP does. The rows stay.
     *
     * @param userId the user
     * @param now the instant of the retirement
     * @return how many codes were retired
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("update UserRecoveryCode c set c.usedAt = :now, c.updatedAt = :now "
            + "where c.userId = :userId and c.usedAt is null")
    int retireUnused(@Param("userId") UUID userId, @Param("now") Instant now);
}

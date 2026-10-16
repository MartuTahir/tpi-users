package ar.edu.utn.frc.tup.p4.usersservice.auth.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistence access for TOTP enrolments.
 */
// Javadoc kept whole: the atomicity note and the @param lines exceed six.
@SuppressWarnings("PMD.CommentSize")
public interface UserTotpRepository extends JpaRepository<UserTotp, UUID> {

    /**
     * Finds the enrolment that counts for a user: the one not disabled.
     *
     * @param userId the user
     * @return the pending or active enrolment, if any
     */
    Optional<UserTotp> findByUserIdAndDisabledAtIsNull(UUID userId);

    /**
     * Whether a user has an enrolment in the given status that is not disabled.
     *
     * @param userId the user
     * @param status the status to look for
     * @return {@code true} when one exists
     */
    boolean existsByUserIdAndStatusAndDisabledAtIsNull(UUID userId, UserTotp.Status status);

    /**
     * Records that a code was accepted for a step, but only if that step is
     * newer than the last one. One statement, so of two concurrent requests
     * with the same code exactly one gets a row back.
     *
     * @param id the enrolment
     * @param step the step the code belongs to
     * @return 1 when the step was newer and is now recorded, 0 otherwise
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("update UserTotp t set t.lastUsedStep = :step "
            + "where t.id = :id and t.disabledAt is null and t.lastUsedStep < :step")
    int advanceLastUsedStep(@Param("id") UUID id, @Param("step") long step);
}

package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Defines StaffInvitationRepository for staff invitations. */
public interface StaffInvitationRepository extends JpaRepository<StaffInvitation, UUID> {
    /**
     * @param tokenHash current token hash
     * @return the locked invitation, if present
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select invitation from StaffInvitation invitation where invitation.tokenHash = :tokenHash")
    Optional<StaffInvitation> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    /**
     * @param tokenHash current token hash
     * @return the invitation, if present
     */
    Optional<StaffInvitation> findByTokenHash(String tokenHash);

    /**
     * @param whitelistEntryId authorized-email row identifier
     * @param states invitation states considered live
     * @return the first matching invitation, if present
     */
    Optional<StaffInvitation> findFirstByWhitelistEntryIdAndStateIn(UUID whitelistEntryId,
            java.util.Collection<ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState> states);

    /**
     * @param id invitation identifier
     * @return the locked invitation, if present
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select invitation from StaffInvitation invitation where invitation.id = :id")
    Optional<StaffInvitation> findByIdForUpdate(@Param("id") UUID id);

    /**
     * @param states invitation states to include
     * @return the platform invitations in those states, newest first
     */
    @Query("select invitation from StaffInvitation invitation where invitation.organizationId is null "
            + "and invitation.state in :states order by invitation.createdAt desc")
    java.util.List<StaffInvitation> findPlatformByStateIn(
            @Param("states") java.util.Collection<ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState> states);
}

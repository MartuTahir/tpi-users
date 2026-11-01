package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitationPack;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Packs carried by platform account invitations. */
public interface StaffInvitationPackRepository
        extends JpaRepository<StaffInvitationPack, StaffInvitationPack.Key> {

    /**
     * @param invitationId the invitation
     * @return the packs it carries
     */
    List<StaffInvitationPack> findByInvitationId(UUID invitationId);

    /**
     * @param invitationIds the invitations
     * @return the packs they carry
     */
    List<StaffInvitationPack> findByInvitationIdIn(Collection<UUID> invitationIds);
}

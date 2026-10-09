package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.UUID;

/** Transactional outbox boundary for staff invitation mail. */
public interface StaffNotificationPort {
    void sendInvitation(UUID invitationId, String email, String role, String rawLink);
}

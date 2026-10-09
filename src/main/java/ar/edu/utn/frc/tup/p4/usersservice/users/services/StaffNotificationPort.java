package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import java.time.Instant;
import java.util.UUID;

/** Transactional outbox boundary for staff invitation mail. */
public interface StaffNotificationPort {
    void requestSubmitted(UUID requestId, String requestedEmail, String reason);

    void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                         RequestStatus result, String reason, UUID requesterUserId);

    void staffInvitationIssued(UUID invitationId, String email, Role role,
                               String firstNames, String rawLink, Instant expiresAt);
}

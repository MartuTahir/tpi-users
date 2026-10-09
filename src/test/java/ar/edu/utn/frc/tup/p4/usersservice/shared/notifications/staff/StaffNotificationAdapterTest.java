package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.staff;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffNotificationAdapterTest {

    @Test
    void lifecyclePreferencesSuppressOnlyOptedOutMail() {
        NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
        UserRepository users = mock(UserRepository.class);
        NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
        StaffNotificationPort adapter = new StaffNotificationAdapter(mails, users, preferences);
        User optedOutAdmin = User.create("Ana", "Admin", "admin@utn.edu.ar", "hash",
                Role.ADMIN, "v1");
        User defaultManager = User.create("Beto", "Manager", "manager@utn.edu.ar", "hash",
                Role.GESTOR, "v1");
        User unrelatedProfessor = User.create("Caro", "Professor", "prof@utn.edu.ar", "hash",
                Role.PROFESSOR, "v1");
        when(users.findAll()).thenReturn(List.of(optedOutAdmin, defaultManager, unrelatedProfessor));
        when(preferences.getPreferences(optedOutAdmin.getId())).thenReturn(Map.of(
                PreferenceKey.STAFF_ACCESS_REQUESTED, false));
        when(preferences.getPreferences(defaultManager.getId())).thenReturn(Map.of(), Map.of(
                PreferenceKey.STAFF_ACCESS_APPROVED, false), Map.of());
        when(users.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(defaultManager));

        adapter.requestSubmitted(UUID.randomUUID(), "new@utn.edu.ar", "course request");

        verify(mails).send(EmailType.WHITELIST_SUBMISSION, defaultManager.getId(),
                defaultManager.getEmail(), Map.of("emailSolicitado", "new@utn.edu.ar",
                        "reason", "course request"));
        verify(mails, never()).send(EmailType.WHITELIST_SUBMISSION, optedOutAdmin.getId(),
                optedOutAdmin.getEmail(), Map.of("emailSolicitado", "new@utn.edu.ar",
                        "reason", "course request"));
        verify(mails, never()).send(EmailType.WHITELIST_SUBMISSION, unrelatedProfessor.getId(),
                unrelatedProfessor.getEmail(), Map.of("emailSolicitado", "new@utn.edu.ar",
                        "reason", "course request"));

        adapter.requestResolved(UUID.randomUUID(), "new@utn.edu.ar", "Prof", RequestStatus.APPROVED,
                "", defaultManager.getId());
        verify(mails, never()).send(EmailType.WHITELIST_DECISION, defaultManager.getId(),
                defaultManager.getEmail(), Map.of("firstNames", "Prof", "emailSolicitado", "new@utn.edu.ar",
                        "resultado", "APPROVED", "reason", ""));

        adapter.requestResolved(UUID.randomUUID(), "new@utn.edu.ar", "Prof", RequestStatus.REJECTED,
                "not eligible", defaultManager.getId());
        verify(mails).send(EmailType.WHITELIST_DECISION, defaultManager.getId(),
                defaultManager.getEmail(), Map.of("firstNames", "Prof", "emailSolicitado", "new@utn.edu.ar",
                        "resultado", "REJECTED", "reason", "not eligible"));
    }

    @Test
    void invitationDeliveryIgnoresLifecycleOptOut() {
        NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
        NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
        StaffNotificationPort adapter = new StaffNotificationAdapter(mails,
                mock(UserRepository.class), preferences);
        UUID invitationId = UUID.randomUUID();
        String rawLink = "https://front.example/staff-invitation#token=secret-token";

        adapter.staffInvitationIssued(invitationId, "invitee@utn.edu.ar", Role.GESTOR,
                "Alicia", rawLink, Instant.parse("2026-10-16T12:00:00Z"));

        verify(mails).send(EmailType.STAFF_INVITATION, "whitelist", invitationId,
                "invitee@utn.edu.ar", Map.of("role", "GESTOR", "firstNames", "Alicia",
                        "enlace", rawLink, "expiresAt", "2026-10-16T12:00:00Z"));
        verify(preferences, never()).getPreferences(any());
    }

}

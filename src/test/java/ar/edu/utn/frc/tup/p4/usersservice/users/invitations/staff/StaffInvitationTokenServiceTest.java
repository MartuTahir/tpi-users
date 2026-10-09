package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StaffInvitationTokenServiceTest {
    private final StaffInvitationRepository repository = mock(StaffInvitationRepository.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final StaffInvitationTokenService service = new StaffInvitationTokenService(repository, ephemeral,
            new StaffInvitationProperties(), new OtpProperties(Duration.ofMinutes(30), Duration.ofMinutes(5), 5),
            new ObjectMapper());

    @Test
    void issuePeekConsumeAndResendPreserveLineage() {
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = service.issue(
                EmailWhitelist.create("person@frc.utn.edu.ar", Role.PROFESSOR, inviterId), inviterId, null, null);
        assertThat(issued.rawToken()).hasSize(43);
        assertThat(issued.invitation().getTokenHash()).isNotEqualTo(issued.rawToken()).hasSize(43);
        String previousHash = issued.invitation().getTokenHash();
        when(repository.findByTokenHashForUpdate(previousHash))
                .thenReturn(Optional.of(issued.invitation()));
        StaffInvitationTokenService.Issued resent = service.resend(issued.rawToken());
        assertThat(resent.invitation().getId()).isEqualTo(issued.invitation().getId());
        assertThat(resent.invitation().getGeneration()).isEqualTo(2);
        assertThat(resent.invitation().getTokenHash()).isNotEqualTo(previousHash);
    }
}

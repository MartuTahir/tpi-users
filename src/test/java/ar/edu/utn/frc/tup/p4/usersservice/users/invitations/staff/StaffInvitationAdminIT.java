package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(FakeBackoffice.Config.class)
class StaffInvitationAdminIT extends AbstractIntegrationTest {

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Autowired WhitelistService whitelist;
    @Autowired UserRepository users;
    @Autowired StaffInvitationRepository invitations;

    @Test
    void roleMatrixAppliesToCreateAndIssuesOnePersistedInvitation() {
        User admin = withPack(users.saveAndFlush(User.createAdminForOrganization(TUP_ID, "Staff", "Admin",
                "staff-admin-" + UUID.randomUUID() + "@example.test", "hash", "v1")));
        User manager = User.createForOrganization(TUP_ID, "Staff", "Manager",
                "staff-manager-" + UUID.randomUUID() + "@example.test", "hash", Role.GESTOR, "v1");
        manager.forceStatusForTest(ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus.ACTIVE);
        User gestor = withPack(users.saveAndFlush(manager));
        String authorized = "staff-invite-" + UUID.randomUUID() + "@frc.utn.edu.ar";

        assertThatThrownBy(() -> whitelist.add(gestor.getId(), "another-" + UUID.randomUUID()
                + "@frc.utn.edu.ar", "ADMIN")).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> whitelist.add(admin.getId(), "external-" + UUID.randomUUID()
                + "@example.test", "ADMIN")).isInstanceOf(ApiException.class);

        UUID adminInviteId = whitelist.add(admin.getId(), "admin-invite-" + UUID.randomUUID() + "@frc.utn.edu.ar", "ADMIN");
        assertThat(invitations.findFirstByWhitelistEntryIdAndStateIn(adminInviteId,
                java.util.List.of(ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState.ISSUED))
                .orElseThrow().getRole()).isEqualTo(Role.ADMIN);

        UUID id = whitelist.add(admin.getId(), authorized, "PROFESSOR");
        StaffInvitation invitation = invitations.findFirstByWhitelistEntryIdAndStateIn(id,
                java.util.List.of(ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState.ISSUED))
                .orElseThrow();
        assertThat(invitation.getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(invitation.getTokenHash()).hasSize(43);
        assertThat(whitelist.list(gestor.getId(), 0, 100).content()).allMatch(entry -> entry.role() != Role.ADMIN);

        whitelist.remove(admin.getId(), id);
        assertThat(invitations.findById(invitation.getId()).orElseThrow().getState())
                .isEqualTo(ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState.REVOKED);
    }
}

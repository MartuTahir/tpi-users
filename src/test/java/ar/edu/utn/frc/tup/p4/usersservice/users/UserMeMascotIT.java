package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The mascot on {@code /me} follows the organization setting and the role of the person. */
@SpringBootTest
class UserMeMascotIT extends AbstractIntegrationTest {

    @Autowired UserService users;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;

    private Organization organization(Mascot mascot, boolean onSignIn, boolean forStudents, boolean forStaff) {
        Organization organization = Organization.create("mas-" + UUID.randomUUID().toString().substring(0, 8),
                "Mascot organization");
        organization.changeMascot(mascot, onSignIn, forStudents, forStaff);
        return organizations.saveAndFlush(organization);
    }

    private User active(Organization organization, Role role) {
        User user = User.createForOrganization(organization.getId(), "Ana", "P",
                "mascot-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    @Test
    void an_organization_by_default_shows_no_mascot_to_anyone() {
        Organization organization = organization(Mascot.NONE, false, false, false);

        assertThat(users.me(active(organization, Role.STUDENT).getId()).mascot()).isEqualTo(Mascot.NONE);
        assertThat(users.me(active(organization, Role.PROFESSOR).getId()).mascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void students_and_staff_are_resolved_by_their_own_checkbox() {
        Organization organization = organization(Mascot.ROBOT, true, true, false);

        assertThat(users.me(active(organization, Role.STUDENT).getId()).mascot()).isEqualTo(Mascot.ROBOT);
        assertThat(users.me(active(organization, Role.PROFESSOR).getId()).mascot()).isEqualTo(Mascot.NONE);
        assertThat(users.me(active(organization, Role.ADMIN).getId()).mascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void unchecking_sign_in_does_not_hide_the_mascot_once_signed_in() {
        Organization organization = organization(Mascot.ROBOT, false, true, true);

        assertThat(users.me(active(organization, Role.STUDENT).getId()).mascot()).isEqualTo(Mascot.ROBOT);
        assertThat(users.me(active(organization, Role.PROFESSOR).getId()).mascot()).isEqualTo(Mascot.ROBOT);
    }

    @Test
    void a_platform_account_never_gets_a_mascot() {
        User platform = repo.saveAndFlush(User.create("Plat", "Form", "plat-" + UUID.randomUUID() + "@example.com",
                "hash", Role.ADMIN, "v1"));

        assertThat(users.me(platform.getId()).mascot()).isEqualTo(Mascot.NONE);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Which mascot each audience sees, resolved from the organization's setting. */
class OrganizationMascotTest {

    @Test
    void a_new_organization_shows_no_mascot_anywhere() {
        Organization organization = Organization.create("acme", "Acme");

        assertThat(organization.getMascot()).isEqualTo(Mascot.NONE);
        assertThat(organization.signInMascot()).isEqualTo(Mascot.NONE);
        assertThat(organization.mascotFor(Role.STUDENT)).isEqualTo(Mascot.NONE);
        assertThat(organization.mascotFor(Role.PROFESSOR)).isEqualTo(Mascot.NONE);
        assertThat(organization.mascotFor(Role.ADMIN)).isEqualTo(Mascot.NONE);
    }

    @Test
    void every_place_on_shows_the_mascot_to_everyone() {
        Organization organization = Organization.create("acme", "Acme");
        organization.changeMascot(Mascot.ROBOT, true, true, true);

        assertThat(organization.signInMascot()).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.STUDENT)).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.PROFESSOR)).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.ADMIN)).isEqualTo(Mascot.ROBOT);
    }

    @Test
    void unchecking_other_roles_hides_the_mascot_from_professors_and_admins_only() {
        Organization organization = Organization.create("acme", "Acme");
        organization.changeMascot(Mascot.ROBOT, true, true, false);

        assertThat(organization.signInMascot()).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.STUDENT)).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.PROFESSOR)).isEqualTo(Mascot.NONE);
        assertThat(organization.mascotFor(Role.ADMIN)).isEqualTo(Mascot.NONE);
    }

    @Test
    void unchecking_sign_in_hides_the_mascot_before_a_session_only() {
        Organization organization = Organization.create("acme", "Acme");
        organization.changeMascot(Mascot.ROBOT, false, true, true);

        assertThat(organization.signInMascot()).isEqualTo(Mascot.NONE);
        assertThat(organization.mascotFor(Role.STUDENT)).isEqualTo(Mascot.ROBOT);
        assertThat(organization.mascotFor(Role.PROFESSOR)).isEqualTo(Mascot.ROBOT);
    }

    @Test
    void none_stores_every_place_off_so_a_later_mascot_does_not_inherit_them() {
        Organization organization = Organization.create("acme", "Acme");
        organization.changeMascot(Mascot.ROBOT, true, true, true);

        organization.changeMascot(Mascot.NONE, true, true, true);

        assertThat(organization.isMascotOnSignIn()).isFalse();
        assertThat(organization.isMascotForStudents()).isFalse();
        assertThat(organization.isMascotForStaff()).isFalse();
        assertThat(organization.signInMascot()).isEqualTo(Mascot.NONE);
    }
}

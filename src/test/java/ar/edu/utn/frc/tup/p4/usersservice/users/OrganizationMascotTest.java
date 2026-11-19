package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;

/** Which mascot each audience sees, resolved from the organization's setting. */
class OrganizationMascotTest {

    /** The length of the mascot column. */
    private static final int MAX_NAME_LENGTH = 32;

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

    @ParameterizedTest
    @EnumSource(value = Mascot.class, names = "NONE", mode = EXCLUDE)
    void every_drawing_can_be_shown_to_everyone(Mascot mascot) {
        Organization organization = Organization.create("acme", "Acme");
        organization.changeMascot(mascot, true, true, true);

        assertThat(organization.getMascot()).isEqualTo(mascot);
        assertThat(organization.signInMascot()).isEqualTo(mascot);
        assertThat(organization.mascotFor(Role.STUDENT)).isEqualTo(mascot);
        assertThat(organization.mascotFor(Role.ADMIN)).isEqualTo(mascot);
    }

    @Test
    void every_name_fits_the_column_and_is_written_the_way_the_ui_kit_does() {
        for (Mascot mascot : Mascot.values()) {
            assertThat(mascot.name()).hasSizeLessThanOrEqualTo(MAX_NAME_LENGTH).matches("[A-Z]+");
        }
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

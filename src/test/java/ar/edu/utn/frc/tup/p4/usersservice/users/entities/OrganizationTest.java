package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrganizationTest {

    @Test
    void a_new_organization_does_not_require_students_to_link_a_git_provider() {
        Organization organization = Organization.create("new-org", "New organization");

        assertThat(organization.isGitLinkRequired()).isFalse();
    }

    @Test
    void an_admin_can_still_require_the_git_link() {
        Organization organization = Organization.create("new-org", "New organization");

        organization.setGitLinkRequired(true);

        assertThat(organization.isGitLinkRequired()).isTrue();
    }
}

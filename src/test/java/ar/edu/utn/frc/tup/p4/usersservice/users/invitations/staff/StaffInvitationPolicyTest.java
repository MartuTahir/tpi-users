package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StaffInvitationPolicyTest {
    private final StaffInvitationPolicy policy = new StaffInvitationPolicy();

    @Test
    void everyActorTargetPairMatchesFixedMatrix() {
        assertThat(policy.canInvite(Role.ADMIN, Role.ADMIN)).isTrue();
        assertThat(policy.canInvite(Role.ADMIN, Role.GESTOR)).isTrue();
        assertThat(policy.canInvite(Role.ADMIN, Role.PROFESSOR)).isTrue();
        assertThat(policy.canInvite(Role.GESTOR, Role.GESTOR)).isTrue();
        assertThat(policy.canInvite(Role.GESTOR, Role.PROFESSOR)).isTrue();
        assertThat(policy.canInvite(Role.GESTOR, Role.ADMIN)).isFalse();
        assertThat(policy.canInvite(Role.PROFESSOR, Role.PROFESSOR)).isFalse();
        assertThat(policy.canInvite(Role.STUDENT, Role.PROFESSOR)).isFalse();
        assertThat(policy.canInvite(Role.ADMIN, Role.STUDENT)).isFalse();
    }

    @Test
    void configurationCanOnlyNarrowFixedMatrix() {
        assertThat(policy.canInvite(Role.GESTOR, Role.ADMIN, true)).isFalse();
        assertThat(policy.canInvite(Role.ADMIN, Role.ADMIN, false)).isFalse();
    }
}

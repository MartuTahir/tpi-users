package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StaffInvitationPropertiesTest {
    @Test
    void bindsValidatedTtlAndRoleOptions() {
        StaffInvitationProperties defaults = new StaffInvitationProperties();
        assertThat(defaults.ttl()).isEqualTo(Duration.ofHours(168));
        assertThat(defaults.institutionalEmailRequired(Role.ADMIN)).isTrue();
        StaffInvitationProperties optional = new StaffInvitationProperties(Duration.ofHours(24),
                java.util.Map.of(Role.PROFESSOR, false), java.util.List.of());
        assertThat(optional.institutionalEmailRequired(Role.PROFESSOR)).isFalse();
        assertThatThrownBy(() -> new StaffInvitationProperties(Duration.ZERO, java.util.Map.of(), java.util.List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

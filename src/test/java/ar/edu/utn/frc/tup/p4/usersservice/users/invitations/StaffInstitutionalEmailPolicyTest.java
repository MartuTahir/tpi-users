package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StaffInstitutionalEmailPolicyTest {
    @Test
    void staffRolesRequireExactInstitutionalDomainByDefault() {
        InstitutionalEmailPolicy policy = new InstitutionalEmailPolicy(
                new InstitutionalDomainsProvider(new RegistrationProperties(
                        java.util.List.of("frc.utn.edu.ar"), java.time.Duration.ofDays(7))));
        StaffInvitationProperties properties = new StaffInvitationProperties();
        assertThat(policy.isAllowed("person@frc.utn.edu.ar")).isTrue();
        assertThat(policy.isAllowed("person@sub.frc.utn.edu.ar")).isFalse();
        assertThat(properties.institutionalEmailRequired(Role.ADMIN)).isTrue();
        assertThat(new StaffInvitationProperties(java.time.Duration.ofHours(168),
                java.util.Map.of(Role.GESTOR, false), java.util.List.of())
                .institutionalEmailRequired(Role.GESTOR)).isFalse();
    }
}

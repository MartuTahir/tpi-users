package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalDomainPolicyFixtures;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StaffInstitutionalEmailPolicyTest {
    private static final java.util.UUID ORGANIZATION_ID = java.util.UUID.randomUUID();

    @Test
    void staffRolesRequireExactInstitutionalDomainByDefault() {
        InstitutionalEmailPolicy policy = InstitutionalDomainPolicyFixtures.policy(
                ORGANIZATION_ID, "frc.utn.edu.ar");
        StaffInvitationProperties properties = new StaffInvitationProperties();
        assertThat(policy.isAllowed("person@frc.utn.edu.ar", ORGANIZATION_ID)).isTrue();
        assertThat(policy.isAllowed("person@sub.frc.utn.edu.ar", ORGANIZATION_ID)).isFalse();
        assertThat(properties.institutionalEmailRequired(Role.ADMIN)).isTrue();
        assertThat(new StaffInvitationProperties(java.time.Duration.ofHours(168),
                java.util.Map.of(Role.GESTOR, false), java.util.List.of())
                .institutionalEmailRequired(Role.GESTOR)).isFalse();
    }
}

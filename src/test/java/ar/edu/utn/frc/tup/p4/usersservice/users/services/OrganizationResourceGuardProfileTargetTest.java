package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A service token carries no organization, so profile reads by a service resolve the target by id. */
class OrganizationResourceGuardProfileTargetTest {

    private static final UUID TUP = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID UBA = UUID.fromString("00000000-0000-4000-8000-0000000000b2");

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationResourceGuard guard =
            new OrganizationResourceGuard(users, mock(SupportGrantService.class));

    private static GatewayPrincipal service(UUID organizationId) {
        return new GatewayPrincipal("service", null, "practical-challenge-service", null, organizationId);
    }

    @Test
    void aServiceWithoutContextReadsAStudentOfAnotherOrganization() {
        User student = User.createForOrganization(UBA, "Ana", "Uba", "ana@uba.ar", "x", Role.STUDENT, null);
        when(users.findByIdAndDeletedAtIsNull(student.getId())).thenReturn(Optional.of(student));

        assertThat(guard.requireProfileTarget(service(null), student.getId())).isEqualTo(UBA);
    }

    @Test
    void aServiceStillCannotReadAPlatformAccount() {
        User platform = User.createForOrganization(null, "Root", "Platform", "root@m10.local", "x", Role.ADMIN, null);
        when(users.findByIdAndDeletedAtIsNull(platform.getId())).thenReturn(Optional.of(platform));

        assertThatThrownBy(() -> guard.requireProfileTarget(service(null), platform.getId()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void anUnknownAccountIsTheUniformNotFound() {
        UUID unknown = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> guard.requireProfileTarget(service(null), unknown))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void aServiceWithAnOrganizationContextKeepsTheOrganizationCheck() {
        User student = User.createForOrganization(UBA, "Ana", "Uba", "ana@uba.ar", "x", Role.STUDENT, null);
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(TUP, student.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> guard.requireProfileTarget(service(TUP), student.getId()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void aPersonKeepsTheOrganizationCheck() {
        User actor = User.createForOrganization(TUP, "Pro", "Tup", "pro@frc.utn.edu.ar", "x", Role.PROFESSOR, null);
        User student = User.createForOrganization(UBA, "Ana", "Uba", "ana@uba.ar", "x", Role.STUDENT, null);
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(TUP, student.getId())).thenReturn(Optional.empty());
        GatewayPrincipal person = new GatewayPrincipal("user", actor.getId(), null, null, TUP);

        assertThatThrownBy(() -> guard.requireProfileTarget(person, student.getId()))
                .isInstanceOf(ApiException.class);
    }
}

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

/** The organization a batch read (such as the mini profiles by id) is limited to. */
class OrganizationResourceGuardReadableScopeTest {

    private static final UUID TUP = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID UBA = UUID.fromString("00000000-0000-4000-8000-0000000000b2");

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationResourceGuard guard =
            new OrganizationResourceGuard(users, mock(SupportGrantService.class));

    private static GatewayPrincipal service(UUID organizationId) {
        return new GatewayPrincipal("service", null, "community-service", null, organizationId);
    }

    @Test
    void aPersonReadsInItsOwnOrganization() {
        User actor = User.createForOrganization(UBA, "Ana", "Uba", "ana@uba.ar", "x", Role.STUDENT, null);
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));

        assertThat(guard.requireReadableScope(new GatewayPrincipal("user", actor.getId(), null, null, UBA)))
                .isEqualTo(UBA);
    }

    @Test
    void aPersonCannotReadInAnotherOrganizationContext() {
        User actor = User.createForOrganization(UBA, "Ana", "Uba", "ana@uba.ar", "x", Role.STUDENT, null);
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> guard.requireReadableScope(
                new GatewayPrincipal("user", actor.getId(), null, null, TUP)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void aPlatformPersonWithoutContextReadsThePlatformNamespace() {
        User root = User.createForOrganization(null, "Root", "Platform", "root@m10.local", "x", Role.ADMIN, null);
        when(users.findByIdAndDeletedAtIsNull(root.getId())).thenReturn(Optional.of(root));

        assertThat(guard.requireReadableScope(new GatewayPrincipal("user", root.getId(), null, null, null)))
                .isNull();
    }

    @Test
    void aServiceReadsInTheOrganizationItAsserts() {
        assertThat(guard.requireReadableScope(service(UBA))).isEqualTo(UBA);
    }

    @Test
    void aServiceWithoutOrganizationIsRejectedInsteadOfFallingBackToTup() {
        assertThatThrownBy(() -> guard.requireReadableScope(service(null)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ApiException.accessDenied().getType()));
    }

    @Test
    void anAnonymousCallerIsDenied() {
        assertThatThrownBy(() -> guard.requireReadableScope(null)).isInstanceOf(ApiException.class);
    }
}

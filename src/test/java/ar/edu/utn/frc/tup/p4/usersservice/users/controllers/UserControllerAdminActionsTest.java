package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminDeactivationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CreateUserRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OnboardingRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RoleChangeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The administrative endpoints act as the signed-in person on the person in the path, and each
 * request field reaches the service in its own place.
 */
class UserControllerAdminActionsTest {

    private final UserService users = mock(UserService.class);
    private final OrganizationResourceGuard organizationGuard = mock(OrganizationResourceGuard.class);
    private final UserController controller = new UserController(users, organizationGuard);
    private final UUID actor = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private final GatewayPrincipal principal = new GatewayPrincipal("user", actor, null);

    @BeforeEach
    void callerOperatesInItsOrganization() {
        when(organizationGuard.requireWritableOwnAccount(principal)).thenReturn(organization);
        when(organizationGuard.requireWritableOrganizationActor(principal)).thenReturn(organization);
        when(organizationGuard.requireWritableTarget(principal, target)).thenReturn(organization);
    }

    @Test
    void finishingTheOnboardingTellsTheServiceWhetherTheTourWasDone() {
        controller.onboarding(principal, new OnboardingRequest(true));

        verify(users).completeOnboarding(actor, organization, true);
    }

    @Test
    void creatingAnAdministratorAnswersWithTheNewId() {
        UUID created = UUID.randomUUID();
        when(users.create(actor, "Ana Maria", "Perez", "ana@utn.edu.ar", "a-password", organization)).thenReturn(created);

        Map<String, String> answer = controller.create(principal,
                new CreateUserRequest("Ana Maria", "Perez", "ana@utn.edu.ar", "a-password"));

        assertThat(answer).containsExactly(Map.entry("id", created.toString()));
    }

    @Test
    void deactivatingActsAsTheCallerOnThePersonInThePathWithTheWholeRequest() {
        AdminDeactivationRequest request = new AdminDeactivationRequest("pw", "123456", "ana@utn.edu.ar");

        controller.deactivate(principal, target, request);

        verify(users).deactivate(actor, target, request, organization);
    }

    @Test
    void changingARoleActsAsTheCallerOnThePersonInThePathWithTheNewRole() {
        controller.changeRole(principal, target, new RoleChangeRequest(Role.GESTOR));

        verify(users).changeRole(actor, target, Role.GESTOR, organization);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MascotSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationMascotSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationMascotSettingsService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Only a signed-in person reaches the mascot setting of their organization. */
class OrganizationMascotSettingsControllerTest {

    private final OrganizationMascotSettingsService service = mock(OrganizationMascotSettingsService.class);
    private final OrganizationMascotSettingsController controller = new OrganizationMascotSettingsController(service);
    private final UUID personId = UUID.randomUUID();
    private final GatewayPrincipal person = new GatewayPrincipal("user", personId, null);

    @Test
    void a_person_reads_the_setting_of_their_organization() {
        OrganizationMascotSettingResponse answer =
                new OrganizationMascotSettingResponse(UUID.randomUUID(), Mascot.ROBOT, true, true, false);
        when(service.mine(personId)).thenReturn(answer);

        assertThat(controller.mine(person)).isSameAs(answer);
    }

    @Test
    void a_person_changes_the_setting_of_their_organization() {
        MascotSetting request = new MascotSetting(Mascot.ROBOT, true, false, true);
        OrganizationMascotSettingResponse answer =
                new OrganizationMascotSettingResponse(UUID.randomUUID(), Mascot.ROBOT, true, false, true);
        when(service.updateMine(personId, request)).thenReturn(answer);

        assertThat(controller.updateMine(person, request)).isSameAs(answer);
    }

    @Test
    void a_missing_principal_is_refused_before_the_service_is_asked() {
        assertThatThrownBy(() -> controller.mine(null)).isInstanceOf(ApiException.class);
        verifyNoInteractions(service);
    }

    @Test
    void a_service_caller_is_refused_before_the_service_is_asked() {
        GatewayPrincipal serviceCaller = new GatewayPrincipal("service", null, null);

        assertThatThrownBy(() -> controller.updateMine(serviceCaller, new MascotSetting(Mascot.NONE, false, false, false)))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(service);
    }
}

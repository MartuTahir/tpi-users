package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.BasePackHistoryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.BasePackAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformBasePackControllerTest {

    private final BasePackAdministration basePacks = mock(BasePackAdministration.class);
    private final PlatformBasePackController controller = new PlatformBasePackController(basePacks);
    private final GatewayPrincipal principal = new GatewayPrincipal("USER", UUID.randomUUID(), null);

    private void refuses(Rule rule, HttpStatus status) {
        doThrow(new PermissionRuleException(rule, Set.of("x.y.z"), "refused"))
                .when(basePacks).remove(principal.id(), "STUDENT", "x.y.z");

        assertThatThrownBy(() -> controller.remove(principal, "STUDENT", "x.y.z"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(status));
    }

    @Test
    void addAndRemoveDelegateWithThePathValues() {
        controller.add(principal, "GESTOR", "course.stats.read");
        controller.remove(principal, "GESTOR", "course.stats.write");

        verify(basePacks).add(principal.id(), "GESTOR", "course.stats.read");
        verify(basePacks).remove(principal.id(), "GESTOR", "course.stats.write");
    }

    @Test
    void aCodeOutsideTheCatalogueIsABadRequest() {
        refuses(Rule.UNKNOWN_PERMISSION, HttpStatus.BAD_REQUEST);
    }

    @Test
    void aMissingPermissionIsForbidden() {
        refuses(Rule.MISSING_PERMISSION, HttpStatus.FORBIDDEN);
    }

    @Test
    void aLockoutIsAConflict() {
        refuses(Rule.LAST_PLATFORM_ADMIN, HttpStatus.CONFLICT);
    }

    @Test
    void anUnknownPackIsNotFound() {
        refuses(Rule.NOT_FOUND, HttpStatus.NOT_FOUND);
    }

    @Test
    void theHistoryNamesEachAction() {
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-10-25T12:00:00Z");
        when(basePacks.history(principal.id(), 20)).thenReturn(List.of(
                new BasePackAdministration.HistoryEntry(UUID.randomUUID(), "STUDENT", "course.stats.read",
                        BasePackAdministration.ADDED, actor, "Ana Perez", at),
                new BasePackAdministration.HistoryEntry(UUID.randomUUID(), "PLATFORM_SUPER_ADMIN",
                        "platform.base-packs.write", FactoryPackSeeder.SEEDED, null, null, at)));

        List<BasePackHistoryResponse> history = controller.history(principal, 20);

        assertThat(history).extracting(BasePackHistoryResponse::action).containsExactly("ADDED", "SEEDED");
        assertThat(history.get(0).actorId()).isEqualTo(actor.toString());
        assertThat(history.get(1).actorId()).isNull();
    }
}

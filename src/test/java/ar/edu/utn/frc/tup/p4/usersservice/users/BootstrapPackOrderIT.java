package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises startup runners together, before either administrator has a pack. */
class BootstrapPackOrderIT extends AbstractIntegrationTest {

    private static final UUID TUP = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired UserRepository users;
    @Autowired UserPackAssignmentRepository assignments;

    @DynamicPropertySource
    static void enableBothBootstraps(DynamicPropertyRegistry registry) {
        registry.add("users.bootstrap.enabled", () -> "true");
        registry.add("users.bootstrap.email", () -> "bootstrap-platform-order@example.org");
        registry.add("users.bootstrap.password", () -> "Bootstrap-Order-Password-123!");
        registry.add("users.bootstrap.tup-admin.email", () -> "bootstrap-tup-order@example.org");
        registry.add("users.bootstrap.tup-admin.password", () -> "Bootstrap-Order-Password-123!");
    }

    @Test
    void startupCreatesPlatformAndTupAdministratorsWithTheirPacks() {
        var platform = users.findByOrganizationIdAndEmailAndDeletedAtIsNull(
                null, "bootstrap-platform-order@example.org").orElseThrow();
        var tup = users.findByOrganizationIdAndEmailAndDeletedAtIsNull(
                TUP, "bootstrap-tup-order@example.org").orElseThrow();

        assertThat(platform.getOrganizationId()).isNull();
        assertThat(tup.getOrganizationId()).isEqualTo(TUP);
        assertThat(assignments.findByUserId(platform.getId())).hasSize(1);
        assertThat(assignments.findByUserId(tup.getId())).hasSize(1);
    }
}

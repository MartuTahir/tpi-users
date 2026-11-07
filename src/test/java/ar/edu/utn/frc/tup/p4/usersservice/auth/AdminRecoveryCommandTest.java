package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminRecoveryCommand;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-32 - RF-ROL-04, DoD criterion #29. */
class AdminRecoveryCommandTest extends AbstractIntegrationTest {

    private static final String TEST_SECRET = "the-installation-secret";

    @DynamicPropertySource
    static void secretHash(DynamicPropertyRegistry registry) {
        String hash = new BCryptPasswordEncoder(4).encode(TEST_SECRET);
        registry.add("users.breakglass.secret-hash", () -> hash);
    }

    @Autowired AdminRecoveryCommand command;
    @Autowired UserRepository repo;
    @Autowired UserPackAssignmentRepository packAssignments;
    @Autowired EffectivePermissionService permissions;

    @Test
    void correctSecretCreatesAnAdminWithForcedPasswordChange() {
        var id = command.recover(TEST_SECRET,
                "Recovery", "Admin", "recovery-" + java.util.UUID.randomUUID() + "@utn.edu.ar",
                "validpassword1");

        assertThat(repo.findById(id)).get().satisfies(u -> {
            assertThat(u.getRole()).isEqualTo(Role.ADMIN);
            assertThat(u.mustChangePassword()).isTrue();
            // DEC-T08: no exception for a break-glass admin - it must fall
            // into the TERMS gate (scenario 2a) on its first login.
            assertThat(u.getAcceptedTermsVersion()).isNull();
            assertThat(u.getTermsAcceptedAt()).isNull();
            // Platform accounts have no onboarding: only the terms gate may remain after the password.
            assertThat(u.isFirstLogin()).isFalse();
            assertThat(u.isGuidedTourCompleted()).isTrue();
        });
    }

    @Test
    void theRecoveredAdminGetsThePlatformSuperAdminPackAndRealPlatformPermissions() {
        var id = command.recover(TEST_SECRET,
                "Recovery", "Admin", "recovery-pack-" + java.util.UUID.randomUUID() + "@utn.edu.ar",
                "validpassword1");

        // Authorization is pack-based: the role label alone grants nothing on the platform.
        assertThat(packAssignments.findByUserId(id)).hasSize(1);
        assertThat(permissions.snapshot(id)).get().satisfies(snapshot ->
                assertThat(snapshot.permissions()).contains(UsersPermissions.PLATFORM_ORGANIZATION_READ));
    }

    @Test
    void wrongSecretCreatesNothing() {
        long before = repo.count();
        assertThatThrownBy(() -> command.recover("wrong", "R", "A",
                "no-" + java.util.UUID.randomUUID() + "@utn.edu.ar", "validpassword1"))
                .isInstanceOf(SecurityException.class);
        assertThat(repo.count()).isEqualTo(before);
    }

    @Test
    void secretNeverAppearsInTheErrorMessage() {
        assertThatThrownBy(() -> command.recover("leakable-secret", "R", "A",
                "x-" + java.util.UUID.randomUUID() + "@utn.edu.ar", "validpassword1"))
                .isInstanceOf(SecurityException.class)
                .hasMessageNotContaining("leakable-secret");
    }

    @Test
    void breakglassLeavesAdminRecoveryInTheOutbox() {
        String email = "recovery-outbox-" + java.util.UUID.randomUUID() + "@utn.edu.ar";
        var id = command.recover(TEST_SECRET, "Recovery", "Admin", email, "validpassword1");

        OutboxEvent event = findOutboxEvent(id, "ADMIN_BREAKGLASS_RECOVERY");
        assertThat(event.getMessageKey()).isEqualTo(id.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("identity.audit.events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("user_id").asText()).isEqualTo(id.toString());
        assertThat(payload.get("email").asText()).isEqualTo(email);
    }

    @Test
    void breakglassEmailsEveryActiveAdmin() {
        String firstEmail = "alert-first-" + java.util.UUID.randomUUID() + "@utn.edu.ar";
        String secondEmail = "alert-second-" + java.util.UUID.randomUUID() + "@utn.edu.ar";
        User first = repo.saveAndFlush(User.createAdmin(
                "First", "Admin", firstEmail, "encoded-password", "v1"));
        User second = repo.saveAndFlush(User.createAdmin(
                "Second", "Admin", secondEmail, "encoded-password", "v1"));

        var recoveredId = command.recover(TEST_SECRET, "Recovery", "Admin",
                "recovery-alert-" + java.util.UUID.randomUUID() + "@utn.edu.ar",
                "validpassword1");

        JsonNode firstAlert = outboxPayload(findOutboxEvent(
                first.getId(), "EMAIL_BREAKGLASS_ALERT"));
        JsonNode secondAlert = outboxPayload(findOutboxEvent(
                second.getId(), "EMAIL_BREAKGLASS_ALERT"));
        assertThat(firstAlert.get("to").asText()).isEqualTo(firstEmail);
        assertThat(secondAlert.get("to").asText()).isEqualTo(secondEmail);
        assertThat(firstAlert.get("variables").get("adminId").asText()).isEqualTo(recoveredId.toString());
        assertThat(secondAlert.get("variables").get("adminId").asText()).isEqualTo(recoveredId.toString());
    }
}

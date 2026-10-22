package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FactoryPackTest {

    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$");
    private static final Set<String> PLATFORM_SCOPED_SERVICE_PERMISSIONS = Set.of(
            "backoffice.audit.read", "notifications.categories.write", "notifications.templates.write",
            "notifications.triggers.write", "sandbox.grading-profile.write");

    @Test
    void thereAreSixPacksAndTheRoleOnesAreTheFourRoles() {
        assertThat(FactoryPack.values()).extracting(Enum::name).containsExactly(
                "STUDENT", "PROFESSOR", "GESTOR", "ADMIN", "ORG_ADMIN", "PLATFORM_SUPER_ADMIN");
    }

    @Test
    void factoryPacksHaveBilingualNamesAndDescriptions() {
        assertThat(FactoryPack.values()).allSatisfy(pack -> {
            assertThat(pack.nameEs()).isNotBlank();
            assertThat(pack.nameEn()).isNotBlank();
            assertThat(pack.descriptionEs()).isNotBlank();
            assertThat(pack.descriptionEn()).isNotBlank();
        });
    }

    @ParameterizedTest
    @EnumSource(FactoryPack.class)
    void everyPermissionIsAWellFormedCode(FactoryPack pack) {
        assertThat(pack.permissions()).allMatch(code -> CODE.matcher(code).matches());
    }

    @ParameterizedTest
    @EnumSource(FactoryPack.class)
    void aPackOnlyHoldsTheScopeOfItsKind(FactoryPack pack) {
        boolean platform = pack.kind() == AccountKind.PLATFORM;

        assertThat(pack.permissions()).allMatch(code ->
                (code.startsWith("platform.") || PLATFORM_SCOPED_SERVICE_PERMISSIONS.contains(code)) == platform);
    }

    @Test
    void rolePacksHaveTheRuntimeMatrixSizes() {
        assertThat(FactoryPack.STUDENT.permissions()).hasSize(40).contains(
                "engine-challenge.attempt.read", "engine-challenge.attempt.write", "engine-challenge.grade.read",
                "engine-challenge.my-attempt.read", "engine-challenge.node-attempt.read",
                "engine-challenge.progress.read", "practical-challenge.attempt.read",
                "practical-challenge.workspace.write");
        assertThat(FactoryPack.PROFESSOR.permissions()).hasSize(88).contains(
                "users.users.read", "users.whitelist-requests.write",
                "backoffice.alerts.read", "backoffice.csat.read", "backoffice.parameter.read",
                "backoffice.reports.read", "engine-challenge.marketplace.read",
                "notifications.moderation.read", "practical-challenge.review-mark.write",
                "notifications.broadcast.write", "practical-challenge.assessment-evidence.read");
    }

    @Test
    void gestorGetsTheHandoffPermissionsIncludingMarketplaceRead() {
        assertThat(FactoryPack.GESTOR.permissions()).hasSize(48).contains(
                "users.users.read", "users.users.write", "users.roles.write",
                "backoffice.alerts.read", "backoffice.reports.read", "backoffice.reports.write",
                "engine-challenge.marketplace.read", "notifications.moderation.read",
                "community.moderator.write", "roadmap.challenge.read");
    }

    @Test
    void theAdminPackHoldsOrganizationSettingsButNotTheProfessorOnlyRequest() {
        assertThat(FactoryPack.ADMIN.permissions()).hasSize(108)
                .contains("users.organization.read", "users.organization.write")
                .contains("backoffice.alerts.write", "backoffice.ingestion.read", "backoffice.parameter.read",
                        "engine-challenge.outbox.purge", "notifications.incident.write",
                        "notifications.retention.write", "practical-challenge.review-mark.write",
                        "users.pack.write", "users.access.write", "accounting.coins.reverse")
                .doesNotContain("users.whitelist-requests.write");
    }

    @Test
    void gestorIsAnAdminWithoutCreationInvitationsHistoryAuditOrRequests() {
        assertThat(FactoryPack.GESTOR.permissions()).isSubsetOf(FactoryPack.ADMIN.permissions())
                .doesNotContain("users.users.create", "users.invitations.write", "users.access-history.read",
                        "users.audit.read", "users.whitelist-requests.write");
    }

    @Test
    void orgAdminDoesEverythingAdminDoesAndAdministersTheOrganization() {
        assertThat(FactoryPack.ORG_ADMIN.permissions()).isEqualTo(FactoryPack.ADMIN.permissions())
                .contains("users.organization.write", "users.pack.write", "users.access.write")
                .hasSize(108);
    }

    @Test
    void theSuperAdminHoldsOnlyPlatformPermissions() {
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).hasSize(15).containsExactlyInAnyOrder(
                "platform.organization.read", "platform.organization.write", "platform.organization.suspend",
                "platform.support.access", "platform.support.write",
                "platform.access.read", "platform.access.write", "platform.account.read", "platform.account.write",
                "platform.pack.write", "backoffice.audit.read", "notifications.categories.write",
                "notifications.templates.write", "notifications.triggers.write", "sandbox.grading-profile.write");
    }

    @Test
    void aRoleMapsToItsPackAndTheNewPacksAreNotRoles() {
        assertThat(FactoryPack.forRole("GESTOR")).isEqualTo(FactoryPack.GESTOR);
        assertThatThrownBy(() -> FactoryPack.forRole("ORG_ADMIN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactoryPack.forRole("PLATFORM_SUPER_ADMIN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactoryPack.forRole("NOBODY")).isInstanceOf(IllegalArgumentException.class);
    }
}

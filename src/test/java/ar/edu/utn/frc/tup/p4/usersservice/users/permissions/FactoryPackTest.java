package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FactoryPackTest {

    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$");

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

        assertThat(pack.permissions()).allMatch(code -> code.startsWith("platform.") == platform);
    }

    @Test
    void studentGetsNothingAndProfessorOnlyWhatItHadBefore() {
        assertThat(FactoryPack.STUDENT.permissions()).isEmpty();
        assertThat(FactoryPack.PROFESSOR.permissions()).containsExactlyInAnyOrder(
                "users.users.read", "users.whitelist-requests.write");
    }

    @Test
    void theAdminPackHoldsOrganizationSettingsButNotTheProfessorOnlyRequest() {
        assertThat(FactoryPack.ADMIN.permissions()).hasSize(14)
                .contains("users.organization.read", "users.organization.write")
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
        assertThat(FactoryPack.ORG_ADMIN.permissions()).containsAll(FactoryPack.ADMIN.permissions())
                .contains("users.organization.write", "users.pack.write", "users.access.write")
                .hasSize(18);
    }

    @Test
    void theSuperAdminHoldsOnlyPlatformPermissions() {
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).containsExactlyInAnyOrder(
                "platform.organization.read", "platform.organization.write", "platform.organization.suspend",
                "platform.support.access", "platform.support.write",
                "platform.access.read", "platform.access.write", "platform.account.read", "platform.account.write",
                "platform.pack.write");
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

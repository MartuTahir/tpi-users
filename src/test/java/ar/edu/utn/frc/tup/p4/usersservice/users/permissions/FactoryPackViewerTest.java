package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The read-only platform pack looks at the platform and cannot change anything. */
class FactoryPackViewerTest {

    @Test
    void theViewerPackOnlyReadsAndIsForPlatformAccounts() {
        FactoryPack viewer = FactoryPack.PLATFORM_VIEWER;

        assertThat(viewer.kind()).isEqualTo(AccountKind.PLATFORM);
        assertThat(viewer.permissions()).isNotEmpty().allMatch(code -> code.endsWith(".read"));
    }

    @Test
    void theViewerPackIsNotMoreThanTheSuperAdministratorHas() {
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions())
                .containsAll(FactoryPack.PLATFORM_VIEWER.permissions());
    }

    @Test
    void theViewerPackIsNotARoleLabel() {
        assertThat(FactoryPack.PLATFORM_VIEWER.name()).matches("^[A-Za-z0-9][A-Za-z0-9_-]{1,59}$");
    }
}

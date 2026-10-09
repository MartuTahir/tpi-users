package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Google link and the backup address are one value while both exist. The
 * domain methods keep that, so the database check never has to be the first to say no.
 */
class UserGoogleTest {

    private static User user() {
        return User.create("Ana", "Perez", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
    }

    @Test
    void linkingStoresTheSubAndTheAddressAndLeavesTheAddressAsVerifiedBackup() {
        User user = user();

        user.linkGoogle("sub-1", "Ana@Gmail.com");

        assertThat(user.isGoogleLinked()).isTrue();
        assertThat(user.getGoogleSub()).isEqualTo("sub-1");
        assertThat(user.getGoogleEmail()).isEqualTo("ana@gmail.com");
        assertThat(user.getSecondaryEmail()).isEqualTo("ana@gmail.com");
        assertThat(user.isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void linkingReleasesAnotherBackupAddress() {
        User user = user();
        user.replaceSecondaryEmail("old@gmail.com");

        user.linkGoogle("sub-1", "new@gmail.com");

        assertThat(user.getSecondaryEmail()).isEqualTo("new@gmail.com");
    }

    @Test
    void unlinkingKeepsTheBackupAddressAndItsProof() {
        User user = user();
        user.linkGoogle("sub-1", "ana@gmail.com");

        user.unlinkGoogle();

        assertThat(user.isGoogleLinked()).isFalse();
        assertThat(user.getGoogleEmail()).isNull();
        assertThat(user.getSecondaryEmail()).isEqualTo("ana@gmail.com");
        assertThat(user.isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void movingTheGoogleAddressMovesTheBackupWithItAndKeepsItVerified() {
        User user = user();
        user.linkGoogle("sub-1", "old@gmail.com");

        user.moveGoogleEmail("New@gmail.com");

        assertThat(user.getGoogleEmail()).isEqualTo("new@gmail.com");
        assertThat(user.getSecondaryEmail()).isEqualTo("new@gmail.com");
        assertThat(user.isSecondaryEmailVerified()).isTrue();
        assertThat(user.getGoogleSub()).isEqualTo("sub-1");
    }

    @Test
    void updatingOnlyTheGoogleAddressIsAllowedWhenThereIsNoBackup() {
        User user = user();
        user.linkGoogle("sub-1", "old@gmail.com");
        user.clearSecondaryEmail();

        user.updateGoogleEmail("new@gmail.com");

        assertThat(user.getGoogleEmail()).isEqualTo("new@gmail.com");
        assertThat(user.getSecondaryEmail()).isNull();
    }

    @Test
    void updatingOnlyTheGoogleAddressIsRefusedWhenABackupIsStored() {
        User user = user();
        user.linkGoogle("sub-1", "old@gmail.com");

        assertThatThrownBy(() -> user.updateGoogleEmail("new@gmail.com"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void whileGoogleIsLinkedOnlyGooglesAddressCanBeTheBackup() {
        User user = user();
        user.linkGoogle("sub-1", "ana@gmail.com");

        assertThatThrownBy(() -> user.replaceSecondaryEmail("other@gmail.com"))
                .isInstanceOf(IllegalStateException.class);
        user.replaceSecondaryEmail("ana@gmail.com");
        assertThat(user.getSecondaryEmail()).isEqualTo("ana@gmail.com");
    }

    @Test
    void removingTheBackupDoesNotUnlinkGoogle() {
        User user = user();
        user.linkGoogle("sub-1", "ana@gmail.com");

        user.clearSecondaryEmail();

        assertThat(user.getGoogleSub()).isEqualTo("sub-1");
        assertThat(user.getGoogleEmail()).isEqualTo("ana@gmail.com");
        assertThat(user.getSecondaryEmail()).isNull();
    }
}

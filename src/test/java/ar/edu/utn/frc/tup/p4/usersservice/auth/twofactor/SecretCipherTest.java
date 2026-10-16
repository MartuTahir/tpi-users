package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Encryption at rest, and the checks on the key that gates start-up. */
class SecretCipherTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static String randomKey(int bytes) {
        byte[] key = new byte[bytes];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private static SecretCipher cipherWith(String key) {
        return new SecretCipher(new TotpKeyMaterial(new TotpProperties(key, "issuer", 1)));
    }

    @Test
    void roundTripsASecret() {
        SecretCipher cipher = cipherWith(randomKey(32));
        UUID user = UUID.randomUUID();
        byte[] secret = TotpGenerator.generateSecret();

        SecretCipher.Sealed sealed = cipher.encrypt(user, secret);

        assertThat(cipher.decrypt(user, sealed)).isEqualTo(secret);
        assertThat(sealed.keyVersion()).isEqualTo(SecretCipher.CURRENT_KEY_VERSION);
        assertThat(sealed.nonce()).hasSize(12);
        assertThat(sealed.ciphertext()).isNotEqualTo(secret);
    }

    @Test
    void usesADifferentNonceAndCiphertextEveryTime() {
        SecretCipher cipher = cipherWith(randomKey(32));
        UUID user = UUID.randomUUID();
        byte[] secret = TotpGenerator.generateSecret();

        SecretCipher.Sealed first = cipher.encrypt(user, secret);
        SecretCipher.Sealed second = cipher.encrypt(user, secret);

        assertThat(first.nonce()).isNotEqualTo(second.nonce());
        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
    }

    @Test
    void rejectsATamperedCiphertext() {
        SecretCipher cipher = cipherWith(randomKey(32));
        UUID user = UUID.randomUUID();
        SecretCipher.Sealed sealed = cipher.encrypt(user, TotpGenerator.generateSecret());
        sealed.ciphertext()[0] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(user, sealed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The TOTP secret could not be decrypted");
    }

    @Test
    void rejectsADifferentKey() {
        UUID user = UUID.randomUUID();
        SecretCipher.Sealed sealed = cipherWith(randomKey(32)).encrypt(user, TotpGenerator.generateSecret());

        assertThatThrownBy(() -> cipherWith(randomKey(32)).decrypt(user, sealed))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsACiphertextMovedToAnotherUser() {
        SecretCipher cipher = cipherWith(randomKey(32));
        SecretCipher.Sealed sealed = cipher.encrypt(UUID.randomUUID(), TotpGenerator.generateSecret());

        assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), sealed))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsAnUnknownKeyVersion() {
        SecretCipher cipher = cipherWith(randomKey(32));
        UUID user = UUID.randomUUID();
        SecretCipher.Sealed sealed = cipher.encrypt(user, TotpGenerator.generateSecret());
        SecretCipher.Sealed future = new SecretCipher.Sealed(sealed.ciphertext(), sealed.nonce(), 2);

        assertThatThrownBy(() -> cipher.decrypt(user, future))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("key version");
    }

    @Test
    void refusesToStartWithoutAKey() {
        assertThatThrownBy(() -> cipherWith(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("users.totp.encryption-key is required");
        assertThatThrownBy(() -> cipherWith("  ")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("users.totp.encryption-key is required");
    }

    @Test
    void refusesAKeyThatIsNotBase64WithoutEchoingIt() {
        String bad = "not*base64*at*all";

        assertThatThrownBy(() -> cipherWith(bad)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not valid base64")
                .hasMessageNotContaining(bad);
    }

    @Test
    void refusesAKeyOfTheWrongLength() {
        String shortKey = randomKey(16);

        assertThatThrownBy(() -> cipherWith(shortKey)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly 32 bytes")
                .hasMessageNotContaining(shortKey);
        assertThatThrownBy(() -> cipherWith(randomKey(33))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void doesNotPrintTheKeyInTheSettingsToString() {
        String key = randomKey(32);

        assertThat(new TotpProperties(key, "issuer", 1).toString()).doesNotContain(key);
    }
}

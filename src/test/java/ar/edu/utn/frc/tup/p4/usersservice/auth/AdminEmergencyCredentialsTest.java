package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyCredentials;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmergencyCodeFormat;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.RecoveryCodes;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpKeyMaterial;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Base64;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Recovery authority fails closed and code hashes are isolated by owner and purpose. */
class AdminEmergencyCredentialsTest {

    private final RecoveryCodes ordinary = new RecoveryCodes(new TotpKeyMaterial(
            new TotpProperties(Base64.getEncoder().encodeToString(new byte[32]), "test", 1)));
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Test
    void missingConfigurationAndMissingOrWrongSecretsCannotAuthorizeIssuance() {
        assertThat(new AdminEmergencyCredentials(encoder, "", ordinary).authorized("anything")).isFalse();
        var configured = new AdminEmergencyCredentials(encoder, encoder.encode("installation-secret"), ordinary);
        assertThat(configured.authorized(null)).isFalse();
        assertThat(configured.authorized("wrong")).isFalse();
        assertThat(configured.authorized("installation-secret")).isTrue();
        char[] owned = "installation-secret".toCharArray();
        try {
            assertThat(configured.authorized(CharBuffer.wrap(owned))).isTrue();
        } finally {
            Arrays.fill(owned, '\0');
        }
        assertThat(owned).containsOnly('\0');
    }

    @Test
    void samePlaintextIsNotInterchangeableAcrossOwnersOrOrdinaryRecoveryStorage() {
        var credentials = new AdminEmergencyCredentials(encoder, "", ordinary);
        UUID owner = UUID.randomUUID();
        String code = credentials.generate();
        assertThat(EmergencyCodeFormat.accepts(code)).isTrue();
        assertThat(credentials.digest(owner, code)).hasSize(64)
                .isNotEqualTo(credentials.digest(UUID.randomUUID(), code)).isNotEqualTo(ordinary.hash(code));
        assertThat(credentials.digest(owner, code.toLowerCase().replace("-", " "))).isEqualTo(credentials.digest(owner, code));
        assertThat(EmergencyCodeFormat.accepts(ordinary.generate())).isFalse();
        assertThat(EmergencyCodeFormat.accepts("123456")).isFalse();
        assertThat(ordinary.looksLikeCode(code)).isFalse();
    }
}

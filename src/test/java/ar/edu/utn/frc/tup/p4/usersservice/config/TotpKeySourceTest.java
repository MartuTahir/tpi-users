package ar.edu.utn.frc.tup.p4.usersservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.env.ConfigTreePropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Where the TOTP key may come from, resolved with the real line of
 * application.properties: the file Vault renders, or the environment variable.
 * The file has to win, because an environment variable beats a Config Tree
 * source and the Vault overlay of the compose drops it for that reason.
 */
class TotpKeySourceTest {

    private static final String FROM_VAULT = "dmF1bHQtdmF1bHQtdmF1bHQtdmF1bHQtdmF1bHQtMzI=";
    private static final String FROM_ENV = "ZW52LWVudi1lbnYtZW52LWVudi1lbnYtZW52LWVudi0zMg==";

    @TempDir Path tree;

    private String line;

    @BeforeEach
    void readTheRealLine() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        line = properties.getProperty("users.totp.encryption-key");
    }

    private String resolve(boolean withFile, boolean withEnv) throws IOException {
        return resolve(withFile, withEnv ? FROM_ENV : null);
    }

    private String resolve(boolean withFile, String envValue) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        if (withFile) {
            Files.writeString(tree.resolve("totp-encryption-key"), FROM_VAULT, StandardCharsets.UTF_8);
            environment.getPropertySources().addLast(new ConfigTreePropertySource("tree", tree));
        }
        if (envValue != null) {
            // A real process environment: it also answers to the relaxed name totp-encryption-key.
            environment.getPropertySources().addFirst(
                    new SystemEnvironmentPropertySource("env", Map.of("TOTP_ENCRYPTION_KEY", envValue)));
        }
        return environment.resolvePlaceholders(line);
    }

    @Test
    void anEmptyEnvironmentVariableHidesTheFileWhichIsWhyTheVaultOverlayDropsIt() throws IOException {
        // The compose always sets the variable, empty when the .env has no value.
        assertThat(resolve(true, "")).isEmpty();
    }

    @Test
    void theLineIsTheOneThatReadsBothSources() {
        assertThat(line).contains("totp-encryption-key").contains("TOTP_ENCRYPTION_KEY");
    }

    @Test
    void takesTheKeyFromTheFileVaultRenders() throws IOException {
        assertThat(resolve(true, false)).isEqualTo(FROM_VAULT);
    }

    @Test
    void takesTheKeyFromTheEnvironmentVariableWhenThereIsNoFile() throws IOException {
        assertThat(resolve(false, true)).isEqualTo(FROM_ENV);
    }

    @Test
    void leavesItBlankWhenThereIsNeitherSoTheServiceRefusesToStart() throws IOException {
        assertThat(resolve(false, false)).isEmpty();
    }
}

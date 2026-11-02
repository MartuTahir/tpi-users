package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database check of organizations.trusted_devices_max repeats the bounds of the request
 * validation. If they diverged, a value the API accepts would reach the database and answer 500.
 */
class TrustedDevicesMaxMigrationTest {

    @Test
    void the_database_check_uses_the_same_bounds_as_the_request_validation() throws IOException {
        try (InputStream sql = getClass().getResourceAsStream(
                "/db/migration/V218__organization_trusted_devices_max.sql")) {
            assertThat(sql).as("migration on the classpath").isNotNull();
            String text = new String(sql.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(text).contains("trusted_devices_max BETWEEN " + TrustedDeviceLimitProvider.MIN
                    + " AND " + TrustedDeviceLimitProvider.MAX);
        }
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** HU #4068 - a missing or broken database must never stop the service. */
class GeoConfigTest {

    GeoConfig config = new GeoConfig();

    @Test
    void with_no_path_configured_the_location_stays_empty() {
        GeoLocator locator = config.geoLocator("");

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_null_path_is_the_same_as_not_configured() {
        assertThat(config.geoLocator(null).locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_path_to_a_file_that_does_not_exist_falls_back_instead_of_failing() {
        GeoLocator locator = config.geoLocator("/no/such/dbip.mmdb");

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_file_that_is_not_a_database_falls_back_instead_of_failing() throws IOException {
        // Under target/, not @TempDir: on Windows the rejected file can stay mapped
        // until GC, and JUnit would fail trying to delete it.
        Path folder = Files.createDirectories(Path.of("target", "geo-test"));
        Path notADatabase = Files.writeString(folder.resolve("broken.mmdb"), "this is not an mmdb file");

        GeoLocator locator = config.geoLocator(notADatabase.toString());

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }
}

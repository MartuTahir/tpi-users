package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoDatabaseUpdater;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.SwitchableGeoLocator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU #4068 - the service starts with the automatic download ON, like in
 * production, when the download server cannot be reached. The other
 * integration tests turn the download off, so this is the one that checks the
 * real wiring: property binding, the updater bean, and that a failing download
 * leaves the service running with an empty location.
 */
@TestPropertySource(properties = {
        "app.geo.auto-download=true",
        "app.geo.download-url=http://localhost:1",
        "app.geo.database-path=target/geo-wiring/dbip-city-lite.mmdb"})
class GeoAutoDownloadWiringIT extends AbstractIntegrationTest {

    @Autowired GeoDatabaseUpdater updater;
    @Autowired GeoLocator locator;

    @Test
    void the_updater_exists_and_a_download_that_cannot_happen_leaves_the_location_empty() {
        assertThat(updater).isNotNull();
        assertThat(locator).isInstanceOf(SwitchableGeoLocator.class);
        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }
}

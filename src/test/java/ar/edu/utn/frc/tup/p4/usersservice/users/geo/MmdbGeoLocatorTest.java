package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.io.File;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU #4068 - lookups against the real DB-IP Lite database. The file is not in
 * git (about 120 MB), so these run only where it exists:
 * {@code ./scripts/download-geo-db.sh}, or {@code APP_GEO_DATABASE_PATH}.
 */
@EnabledIf("databaseAvailable")
class MmdbGeoLocatorTest {

    private static MmdbGeoLocator locator;

    static File database() {
        String configured = System.getenv("APP_GEO_DATABASE_PATH");
        return new File(configured == null || configured.isBlank() ? "geo-data/dbip-city-lite.mmdb" : configured);
    }

    static boolean databaseAvailable() {
        return database().isFile();
    }

    @BeforeAll
    static void open() throws IOException {
        locator = new MmdbGeoLocator(database());
    }

    @AfterAll
    static void close() throws IOException {
        locator.close();
    }

    @Test
    void a_public_ip_resolves_to_its_country() {
        // Google Public DNS: a stable, well-known US address.
        assertThat(locator.locate("8.8.8.8").country()).isEqualTo("US");
    }

    @Test
    void a_public_ipv6_resolves_too() {
        // Anycast: the country is the database's call, so only its shape is asserted.
        assertThat(locator.locate("2001:4860:4860::8888").country()).hasSize(2);
    }

    @Test
    void private_loopback_and_link_local_addresses_are_unknown() {
        for (String ip : new String[] {"192.168.1.10", "10.0.0.5", "172.18.0.5", "127.0.0.1", "::1", "169.254.1.1"}) {
            assertThat(locator.locate(ip)).as(ip).isEqualTo(GeoLocation.UNKNOWN);
        }
    }

    @Test
    void anything_that_is_not_an_ip_literal_is_unknown_and_never_queries_dns() {
        for (String text : new String[] {null, "", "cafe", "example.com", "ab.cd", "1.2.3", "999.1.1.1.1"}) {
            assertThat(locator.locate(text)).as(String.valueOf(text)).isEqualTo(GeoLocation.UNKNOWN);
        }
    }
}

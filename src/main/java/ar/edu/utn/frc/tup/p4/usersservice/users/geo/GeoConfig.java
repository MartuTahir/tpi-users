package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;
import java.io.IOException;

/**
 * Builds the {@link GeoLocator} the service uses. It starts with the database
 * file if there is a readable one, and otherwise with a locator that resolves
 * nothing: a missing or broken file must never stop the service or a login, it
 * only costs the location in the access history. {@link GeoDatabaseUpdater}
 * downloads the file and switches over to it when it appears.
 */
@Configuration
public class GeoConfig {

    /** Logger; never receives an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(GeoConfig.class);

    /**
     * @param databasePath path to the {@code .mmdb} file; blank means "not configured"
     * @return the locator to use, which can be switched to a new database later
     */
    @Bean
    public SwitchableGeoLocator geoLocator(@Value("${app.geo.database-path:}") String databasePath) {
        return new SwitchableGeoLocator(initial(databasePath));
    }

    private static GeoLocator initial(String databasePath) {
        if (databasePath == null || databasePath.isBlank()) {
            LOG.info("GEO_DISABLED app.geo.database-path is not set: location stays empty");
            return ip -> GeoLocation.UNKNOWN;
        }
        File database = new File(databasePath);
        if (!database.isFile()) {
            LOG.info("GEO_WAITING no database file yet: location stays empty until one is downloaded");
            return ip -> GeoLocation.UNKNOWN;
        }
        try {
            MmdbGeoLocator locator = new MmdbGeoLocator(database);
            LOG.info("GEO_ENABLED database loaded");
            return locator;
        } catch (IOException | RuntimeException unreadable) {
            LOG.warn("GEO_DISABLED database could not be read cause={}", unreadable.getClass().getSimpleName());
            return ip -> GeoLocation.UNKNOWN;
        }
    }
}

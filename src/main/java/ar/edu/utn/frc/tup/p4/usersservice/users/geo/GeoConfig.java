package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the default {@link GeoLocator}, which any real implementation replaces. */
@Configuration
public class GeoConfig {

    /** @return a locator that resolves nothing until a real one is wired in */
    @Bean
    @ConditionalOnMissingBean(GeoLocator.class)
    public GeoLocator unknownGeoLocator() {
        return ip -> GeoLocation.UNKNOWN;
    }
}

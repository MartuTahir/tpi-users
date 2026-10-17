package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Where the person-permission catalogue is read from ({@code users.permissions}).
 *
 * @param catalogPath file compose generates; blank leaves the catalogue empty,
 *     and when set a missing or invalid file fails the startup
 */
@ConfigurationProperties(prefix = "users.permissions")
public record PermissionCatalogProperties(@Name("catalog-path") String catalogPath) {

    /**
     * Tells whether a catalogue file is configured.
     *
     * @return {@code true} when the path is not blank
     */
    public boolean configured() {
        return catalogPath != null && !catalogPath.isBlank();
    }
}

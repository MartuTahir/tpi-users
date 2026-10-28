package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * The generated permission catalogue locations.
 *
 * @param catalogPath main generated file; blank leaves the catalogue empty
 * @param i18nPath optional English sidecar; unavailable files use Spanish text
 */
@ConfigurationProperties(prefix = "users.permissions")
public record PermissionCatalogProperties(@Name("catalog-path") String catalogPath,
                                          @Name("i18n-path") String i18nPath) {

    /**
     * Tells whether a catalogue file is configured.
     *
     * @return {@code true} when the path is not blank
     */
    public boolean configured() {
        return catalogPath != null && !catalogPath.isBlank();
    }

    /**
     * Tells whether the optional English sidecar has a path configured.
     *
     * @return {@code true} when the path is not blank
     */
    public boolean i18nConfigured() {
        return i18nPath != null && !i18nPath.isBlank();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads the permission catalogue once, at startup. A configured file that is
 * missing, unreadable or invalid stops the application, so Users never becomes
 * ready with a catalogue it cannot trust. Nothing reloads it at runtime.
 */
@Configuration(proxyBeanMethods = false)
public class PermissionCatalogConfig {

    /** Startup log: the revision and the count, never the content. */
    private static final Logger LOG = LoggerFactory.getLogger(PermissionCatalogConfig.class);

    /**
     * Builds the catalogue from the configured file.
     *
     * @param properties where the file lives, if anywhere
     * @return the validated catalogue, or an empty one when no file is configured
     */
    @Bean
    public PermissionCatalog permissionCatalog(PermissionCatalogProperties properties) {
        if (!properties.configured()) {
            LOG.warn("permission catalogue not configured (users.permissions.catalog-path): no permission exists");
            return PermissionCatalog.empty();
        }
        Path file = Path.of(properties.catalogPath());
        try {
            PermissionCatalog catalog = PermissionCatalog.parse(Files.readString(file, StandardCharsets.UTF_8));
            if (properties.i18nConfigured()) {
                Path translations = Path.of(properties.i18nPath());
                if (Files.isRegularFile(translations)) {
                    try {
                        catalog = catalog.withTranslations(Files.readString(translations, StandardCharsets.UTF_8));
                    } catch (IOException | IllegalArgumentException e) {
                        LOG.warn("permission catalogue translations unavailable at {}: {}", translations,
                                e.getMessage());
                    }
                }
            }
            LOG.info("permission catalogue loaded: revision={} permissions={}", catalog.revision(), catalog.size());
            return catalog;
        } catch (IOException e) {
            throw new IllegalStateException("cannot read the permission catalogue at " + file + ": " + e, e);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("invalid permission catalogue at " + file + ": " + e.getMessage(), e);
        }
    }
}

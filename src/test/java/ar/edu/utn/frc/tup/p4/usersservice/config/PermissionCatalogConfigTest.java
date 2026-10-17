package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PermissionCatalogConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Wiring.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PermissionCatalogProperties.class)
    @Import(PermissionCatalogConfig.class)
    static class Wiring { }

    private static String resource(String name) throws IOException {
        try (InputStream in = PermissionCatalogConfigTest.class.getResourceAsStream("/permission-catalog/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void withoutAPathTheCatalogueIsEmptyAndTheApplicationStarts() {
        runner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertThat(context.getBean(PermissionCatalog.class).size()).isZero();
        });
    }

    @Test
    void aValidFileIsLoadedAtStartup(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("permissions.json");
        Files.writeString(file, resource("rendered-by-compose.json"), StandardCharsets.UTF_8);

        runner.withPropertyValues("users.permissions.catalog-path=" + file).run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            PermissionCatalog catalog = context.getBean(PermissionCatalog.class);
            assertThat(catalog.size()).isEqualTo(3);
            assertThat(catalog.contains("course.cohort.write")).isTrue();
        });
    }

    @Test
    void aMissingFileFailsTheStartup(@TempDir Path dir) {
        Path file = dir.resolve("absent.json");

        runner.withPropertyValues("users.permissions.catalog-path=" + file).run(context ->
                assertThat(context.getStartupFailure()).isNotNull()
                        .hasStackTraceContaining("cannot read the permission catalogue"));
    }

    @Test
    void anEditedFileFailsTheStartupAndNamesTheFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("permissions.json");
        Files.writeString(file, resource("rendered-by-compose.json").replace("Curso: ver", "Curso: mirar"),
                StandardCharsets.UTF_8);

        runner.withPropertyValues("users.permissions.catalog-path=" + file).run(context ->
                assertThat(context.getStartupFailure()).isNotNull()
                        .hasStackTraceContaining("invalid permission catalogue at")
                        .hasStackTraceContaining("does not match the content"));
    }

    @Test
    void anEmptyFileFailsTheStartup(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("permissions.json");
        Files.writeString(file, "", StandardCharsets.UTF_8);

        runner.withPropertyValues("users.permissions.catalog-path=" + file).run(context ->
                assertThat(context.getStartupFailure()).isNotNull());
    }
}

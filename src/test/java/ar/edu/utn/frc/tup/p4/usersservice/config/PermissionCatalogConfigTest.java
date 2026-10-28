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
        Path i18n = dir.resolve("permissions.i18n.json");
        Files.writeString(i18n, "{\"revision\":\"3c7719e4493ee47e7b454443146e01f812bad89107732284e052f8413149b9f8\","
                + "\"permissions\":[{\"code\":\"course.cohort.read\",\"label_en\":\"Read cohorts\","
                + "\"description_en\":\"Read cohort details.\"}]}", StandardCharsets.UTF_8);

        runner.withPropertyValues("users.permissions.catalog-path=" + file,
                "users.permissions.i18n-path=" + i18n).run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            PermissionCatalog catalog = context.getBean(PermissionCatalog.class);
            assertThat(catalog.size()).isEqualTo(4);
            assertThat(catalog.contains("course.cohort.write")).isTrue();
            assertThat(catalog.find("course.cohort.read")).get()
                    .extracting(PermissionCatalog.Entry::labelEn).isEqualTo("Read cohorts");
        });
    }

    @Test
    void aMissingTranslationFileKeepsSpanishLabels(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("permissions.json");
        Files.writeString(file, resource("rendered-by-compose.json"), StandardCharsets.UTF_8);

        runner.withPropertyValues("users.permissions.catalog-path=" + file,
                "users.permissions.i18n-path=" + dir.resolve("absent-i18n.json")).run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertThat(context.getBean(PermissionCatalog.class).find("course.cohort.read")).get()
                    .extracting(PermissionCatalog.Entry::labelEn).isEqualTo("Curso: ver");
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

package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.prepost.PreAuthorize;

class AnnotationValidatorTest {
    final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class));

    static class Good {
        @RequirePermission("course.cohort.read")
        public String read() { return "ok"; }
    }

    @RequirePermission("course.cohort.write")
    static class GoodOnClass {
        public String write() { return "ok"; }
    }

    static class Typo {
        @RequirePermission("course.cohort")
        public String broken() { return "no"; }
    }

    static class Wildcard {
        @RequirePermission("course.*.read")
        public String broken() { return "no"; }
    }

    static class Unlisted {
        @RequirePermission("course.cohort.delete")
        public String missing() { return "no"; }
    }

    static class ValidServiceScopes {
        @PreAuthorize("hasAuthority('course.cohort.read') and hasRole('MS')")
        @RequirePermission(value = "course.cohort.read", serviceScopes = "course.cohort.read")
        public String read() { return "ok"; }
    }

    static class ServiceOnlyScope {
        @PreAuthorize("hasRole('MS') and hasAuthority('users.assets.write')")
        @RequirePermission(value = "users.assets.write", serviceScopes = "users.assets.write")
        public String write() { return "ok"; }
    }

    static class MixedPersonAndServiceScope {
        @PreAuthorize("principal.isPerson() or hasAuthority('users.profile.read')")
        @RequirePermission(value = "users.profile.read", serviceScopes = "users.profile.read")
        public String read() { return "ok"; }
    }

    static class InvalidServiceScopes {
        @PreAuthorize("hasAuthority('course.cohort.read')")
        @RequirePermission(value = "course.cohort.read", serviceScopes = "course.cohort.write")
        public String read() { return "no"; }
    }

    static class RoleNamedAsServiceScope {
        @PreAuthorize("hasRole('MS')")
        @RequirePermission(value = "course.cohort.read", serviceScopes = "MS")
        public String read() { return "no"; }
    }

    @Configuration(proxyBeanMethods = false)
    static class GoodConfig {
        @Bean Good good() { return new Good(); }
        @Bean GoodOnClass goodOnClass() { return new GoodOnClass(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class TypoConfig {
        @Bean Typo typo() { return new Typo(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class WildcardConfig {
        @Bean Wildcard wildcard() { return new Wildcard(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class UnlistedConfig {
        @Bean Good good() { return new Good(); }
        @Bean Unlisted unlisted() { return new Unlisted(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ValidServiceScopesConfig {
        @Bean ValidServiceScopes scoped() { return new ValidServiceScopes(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceOnlyScopeConfig {
        @Bean ServiceOnlyScope scoped() { return new ServiceOnlyScope(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class MixedPersonAndServiceScopeConfig {
        @Bean MixedPersonAndServiceScope scoped() { return new MixedPersonAndServiceScope(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class InvalidServiceScopesConfig {
        @Bean InvalidServiceScopes scoped() { return new InvalidServiceScopes(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class RoleNamedAsServiceScopeConfig {
        @Bean RoleNamedAsServiceScope scoped() { return new RoleNamedAsServiceScope(); }
    }

    private Path catalogue(Path dir) throws IOException {
        Path file = dir.resolve("permissions.json");
        Files.writeString(file, """
                {"revision":"x","permissions":[
                {"code":"course.cohort.read","label":"l","description":"d","scope":"organization","service":"course"},
                {"code":"course.cohort.write","label":"l","description":"d","scope":"organization","service":"course"}]}""");
        return file;
    }

    @Test void wellFormedCodesStartWithoutACatalogue() {
        runner.withUserConfiguration(GoodConfig.class).run(context -> assertThat(context).hasNotFailed());
    }

    @Test void aCodeThatIsNotThreePartsFailsTheStartup() {
        runner.withUserConfiguration(TypoConfig.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("course.cohort");
        });
    }

    @Test void aWildcardFailsTheStartup() {
        runner.withUserConfiguration(WildcardConfig.class).run(context -> assertThat(context).hasFailed());
    }

    @Test void everyCodeInTheCatalogueStarts(@TempDir Path dir) throws IOException {
        runner.withUserConfiguration(GoodConfig.class)
                .withPropertyValues("authz.catalog-path=" + catalogue(dir))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test void aCodeMissingFromTheCatalogueFailsTheStartupAndNamesIt(@TempDir Path dir) throws IOException {
        runner.withUserConfiguration(UnlistedConfig.class)
                .withPropertyValues("authz.catalog-path=" + catalogue(dir))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("course.cohort.delete");
                });
    }

    @Test void anUnreadableCatalogueFailsTheStartup(@TempDir Path dir) {
        runner.withUserConfiguration(GoodConfig.class)
                .withPropertyValues("authz.catalog-path=" + dir.resolve("absent.json"))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void serviceScopesContainedInPreAuthorizeStart() {
        runner.withUserConfiguration(ValidServiceScopesConfig.class)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test void aServiceOnlyScopeDoesNotNeedToBeInThePersonCatalogue(@TempDir Path dir) throws IOException {
        runner.withUserConfiguration(ServiceOnlyScopeConfig.class)
                .withPropertyValues("authz.catalog-path=" + catalogue(dir))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test void aMixedPersonAndServiceEndpointStillNeedsItsPersonPermission(@TempDir Path dir) throws IOException {
        runner.withUserConfiguration(MixedPersonAndServiceScopeConfig.class)
                .withPropertyValues("authz.catalog-path=" + catalogue(dir))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("users.profile.read");
                });
    }

    @Test void serviceScopesOutsidePreAuthorizeScopesFailWithMethodDetails() {
        runner.withUserConfiguration(InvalidServiceScopesConfig.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("InvalidServiceScopes.read")
                    .hasStackTraceContaining("course.cohort.write")
                    .hasStackTraceContaining("outside @PreAuthorize scopes");
        });
    }

    @Test void serviceRoleCannotBeDeclaredAsAServiceScope() {
        runner.withUserConfiguration(RoleNamedAsServiceScopeConfig.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("Invalid serviceScopes")
                    .hasStackTraceContaining("RoleNamedAsServiceScope.read");
        });
    }
}

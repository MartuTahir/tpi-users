package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ScopeCatalogTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableScopeCatalog.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ScopeCatalog.class)
    static class EnableScopeCatalog { }

    @Test
    void validCatalogBindsAndResolvesScopeToItsAudience() {
        runner.withPropertyValues(
                        "users.scopes.catalog=users.profile.read:users-service,market.catalog.read:market-service")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ScopeCatalog catalog = context.getBean(ScopeCatalog.class);
                    assertThat(catalog.isIssuable("market.catalog.read")).isTrue();
                    assertThat(catalog.audienceFor("market.catalog.read")).isEqualTo("market-service");
                    assertThat(catalog.issuableScopes())
                            .containsExactlyInAnyOrder("users.profile.read", "market.catalog.read");
                    assertThat(catalog.isIssuable("market.catalog.write")).isFalse();
                    assertThat(catalog.audienceFor("market.catalog.write")).isNull();
                });
    }

    @Test
    void scopeMayContainColonsBecauseTheLastOneSeparatesTheAudience() {
        runner.withPropertyValues("users.scopes.catalog=users:directory:search:users-service")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ScopeCatalog catalog = context.getBean(ScopeCatalog.class);
                    assertThat(catalog.audienceFor("users:directory:search")).isEqualTo("users-service");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "market.catalog.read",
            ":market-service",
            "market.catalog.read:",
            "users.profile.read:users-service,users.profile.read:market-service"
    })
    void malformedEntryFailsStartup(String catalog) {
        runner.withPropertyValues("users.scopes.catalog=" + catalog)
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("users.scopes.catalog"));
    }

    @Test
    void emptyCatalogFailsStartup() {
        runner.withPropertyValues("users.scopes.catalog=")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("users.scopes.catalog"));
    }
}

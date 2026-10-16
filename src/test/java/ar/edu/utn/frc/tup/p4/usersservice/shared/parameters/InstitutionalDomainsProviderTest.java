package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InstitutionalDomainsProviderTest {

    private static InstitutionalDomainsProvider provider(String... seed) {
        return new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of(seed), Duration.ofDays(7)));
    }

    @Test
    void starts_with_the_normalized_seed() {
        InstitutionalDomainsProvider domains = provider(" @FRC.UTN.EDU.AR ", "utn.edu.ar");

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
        assertThat(domains.version()).isZero();
    }

    @Test
    void a_newer_version_replaces_the_value() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.refresh(List.of("utn.edu.ar"), 1);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);
    }

    @Test
    void an_equal_or_older_version_is_ignored() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.refresh(List.of("utn.edu.ar"), 2);
        domains.refresh(List.of("gmail.com"), 2);
        domains.refresh(List.of("gmail.com"), 1);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(2);
    }

    @Test
    void a_null_value_never_replaces_the_current_domains() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.refresh(null, 3);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isZero();
    }

    @Test
    void an_empty_value_never_replaces_the_current_domains() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.refresh(List.of(), 1);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isZero();
    }

    @Test
    void reconcile_applies_a_newer_version() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.reconcile(List.of("utn.edu.ar"), 1);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);
    }

    @Test
    void reconcile_applies_a_different_value_under_the_same_version() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.refresh(List.of("utn.edu.ar"), 1);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);
    }

    @Test
    void reconcile_ignores_a_single_lower_read_that_raced_a_newer_event() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.refresh(List.of("utn.edu.ar"), 3);

        domains.reconcile(List.of("frc.utn.edu.ar"), 2);
        domains.reconcile(List.of("utn.edu.ar"), 3);
        domains.reconcile(List.of("frc.utn.edu.ar"), 2);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(3);
    }

    @Test
    void reconcile_follows_a_reset_backoffice_once_a_second_read_confirms_it() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.refresh(List.of("utn.edu.ar"), 5);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);
        assertThat(domains.version()).isEqualTo(5);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);
        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);

        domains.refresh(List.of("frc.utn.edu.ar", "utn.edu.ar"), 2);
        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
    }

    @Test
    void reconcile_never_applies_an_empty_value() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.reconcile(List.of(), 1);
        domains.reconcile(null, 1);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isZero();
    }
}

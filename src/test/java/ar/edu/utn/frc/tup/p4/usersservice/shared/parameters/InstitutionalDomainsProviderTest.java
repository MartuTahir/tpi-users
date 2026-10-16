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

        domains.reconcile(List.of(" @UTN.EDU.AR "), 1);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);
    }

    @Test
    void the_same_version_and_value_is_a_no_op() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 2);

        domains.reconcile(List.of("utn.edu.ar"), 2);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(2);
    }

    @Test
    void a_different_value_under_the_same_version_is_applied() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 1);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);
    }

    @Test
    void a_single_lower_read_that_raced_a_change_is_ignored() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 3);

        domains.reconcile(List.of("frc.utn.edu.ar"), 2);
        domains.reconcile(List.of("utn.edu.ar"), 3);
        domains.reconcile(List.of("frc.utn.edu.ar"), 2);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(3);
    }

    @Test
    void a_reset_backoffice_is_followed_once_a_matching_second_read_confirms_it() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 5);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);
        assertThat(domains.version()).isEqualTo(5);

        domains.reconcile(List.of("frc.utn.edu.ar"), 1);
        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isEqualTo(1);

        domains.reconcile(List.of("frc.utn.edu.ar", "utn.edu.ar"), 2);
        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
    }

    @Test
    void two_lower_reads_that_disagree_do_not_confirm_a_reset() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 5);

        domains.reconcile(List.of("a.edu.ar"), 2);
        domains.reconcile(List.of("b.edu.ar"), 4);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(5);
    }

    @Test
    void the_same_lower_version_with_other_domains_does_not_confirm_a_reset() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");
        domains.reconcile(List.of("utn.edu.ar"), 5);

        domains.reconcile(List.of("a.edu.ar"), 2);
        domains.reconcile(List.of("b.edu.ar"), 2);

        assertThat(domains.domains()).containsExactly("utn.edu.ar");
        assertThat(domains.version()).isEqualTo(5);

        domains.reconcile(List.of("b.edu.ar"), 2);

        assertThat(domains.domains()).containsExactly("b.edu.ar");
        assertThat(domains.version()).isEqualTo(2);
    }

    @Test
    void an_empty_or_null_value_never_replaces_the_current_domains() {
        InstitutionalDomainsProvider domains = provider("frc.utn.edu.ar");

        domains.reconcile(List.of(), 1);
        domains.reconcile(null, 1);

        assertThat(domains.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(domains.version()).isZero();
    }
}

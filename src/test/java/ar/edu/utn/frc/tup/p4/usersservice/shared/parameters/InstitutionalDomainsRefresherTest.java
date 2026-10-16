package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The startup read and the periodic refresh reconcile the cache with
 * Backoffice; a failed read keeps what the cache holds.
 */
class InstitutionalDomainsRefresherTest {

    private BackofficeParameterClient client;
    private InstitutionalDomainsProvider provider;
    private InstitutionalDomainsRefresher refresher;

    @BeforeEach
    void setUp() {
        client = mock(BackofficeParameterClient.class);
        provider = new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)));
        refresher = new InstitutionalDomainsRefresher(client, provider);
    }

    @Test
    void startup_applies_the_value_backoffice_answers() {
        when(client.fetchDomainParameter())
                .thenReturn(Optional.of(new ParameterValue(List.of("utn.edu.ar"), 1)));

        refresher.onReady();

        assertThat(provider.domains()).containsExactly("utn.edu.ar");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void a_failed_read_keeps_the_current_domains() {
        when(client.fetchDomainParameter()).thenReturn(Optional.empty());

        refresher.onReady();
        refresher.refresh();

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void a_refresh_picks_up_a_change_whose_event_was_lost() {
        when(client.fetchDomainParameter())
                .thenReturn(Optional.of(new ParameterValue(List.of("frc.utn.edu.ar"), 1)))
                .thenReturn(Optional.of(new ParameterValue(List.of("frc.utn.edu.ar", "utn.edu.ar"), 2)));

        refresher.onReady();
        refresher.refresh();

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
        assertThat(provider.version()).isEqualTo(2);
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InstitutionalDomainsProviderTest {
    @Test
    void caches_effective_values_per_organization_and_accepts_an_empty_policy() {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        UUID orgA = UUID.randomUUID();
        UUID orgB = UUID.randomUUID();
        when(client.fetchDomainParameter(orgA)).thenReturn(Optional.of(new ParameterValue(List.of(), 1)));
        when(client.fetchDomainParameter(orgB)).thenReturn(Optional.of(
                new ParameterValue(List.of(" @Example.EDU ", "example.edu"), 1)));
        InstitutionalDomainsProvider provider = provider(client, new TestClock());

        assertThat(provider.domains(orgA)).isEmpty();
        assertThat(provider.domains(orgB)).containsExactly("example.edu");
        assertThat(provider.domains(orgA)).isEmpty();
        verify(client).fetchDomainParameter(orgA);
        verify(client).fetchDomainParameter(orgB);
    }

    @Test
    void uses_the_last_good_value_for_five_minutes_then_returns_503() {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        UUID organizationId = UUID.randomUUID();
        when(client.fetchDomainParameter(organizationId)).thenReturn(
                Optional.of(new ParameterValue(List.of("frc.utn.edu.ar"), 1)),
                Optional.empty(), Optional.empty());
        TestClock clock = new TestClock();
        InstitutionalDomainsProvider provider = provider(client, clock);

        assertThat(provider.domains(organizationId)).containsExactly("frc.utn.edu.ar");
        clock.advance(Duration.ofSeconds(61));
        assertThat(provider.domains(organizationId)).containsExactly("frc.utn.edu.ar");
        clock.advance(Duration.ofSeconds(240));

        assertThatThrownBy(() -> provider.domains(organizationId))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getStatus().value()).isEqualTo(503));
    }

    @Test
    void returns_503_when_backoffice_fails_without_a_cached_value() {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        UUID organizationId = UUID.randomUUID();
        when(client.fetchDomainParameter(organizationId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider(client, new TestClock()).domains(organizationId))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getStatus().value()).isEqualTo(503));
    }

    @Test
    void valid_domains_are_kept_when_only_some_entries_are_invalid() {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        UUID organizationId = UUID.randomUUID();
        when(client.fetchDomainParameter(organizationId)).thenReturn(
                Optional.of(new ParameterValue(List.of("com", "example.edu"), 1)));

        assertThat(provider(client, new TestClock()).domains(organizationId)).containsExactly("example.edu");
    }

    private static InstitutionalDomainsProvider provider(BackofficeParameterClient client, Clock clock) {
        return new InstitutionalDomainsProvider(client, Duration.ofSeconds(60), Duration.ofMinutes(5), clock);
    }

    private static final class TestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
        void advance(Duration duration) { now.updateAndGet(value -> value.plus(duration)); }
    }
}

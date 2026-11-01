package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Test policies backed by an organization-specific Backoffice response. */
public final class InstitutionalDomainPolicyFixtures {
    private InstitutionalDomainPolicyFixtures() {
    }

    public static InstitutionalDomainsProvider provider(UUID organizationId, String... domains) {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        when(client.fetchDomainParameter(organizationId))
                .thenReturn(Optional.of(new ParameterValue(List.of(domains), 1)));
        return new InstitutionalDomainsProvider(client, Duration.ofSeconds(60), Duration.ofMinutes(5),
                Clock.systemUTC());
    }

    public static InstitutionalEmailPolicy policy(UUID organizationId, String... domains) {
        return new InstitutionalEmailPolicy(provider(organizationId, domains));
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstitutionalEmailPolicyTest {
    @Test
    void a_nonempty_organization_policy_accepts_only_an_exact_allowed_domain() {
        UUID organizationId = UUID.randomUUID();
        InstitutionalEmailPolicy policy = policy(organizationId, List.of("frc.utn.edu.ar"));

        assertThat(policy.isAllowed("ana@FRC.UTN.EDU.AR", organizationId)).isTrue();
        assertThat(policy.isAllowed("ana@other.frc.utn.edu.ar", organizationId)).isFalse();
        assertThat(policy.isAllowed("ana@gmail.com", organizationId)).isFalse();
    }

    @Test
    void an_empty_organization_policy_is_unrestricted() {
        UUID organizationId = UUID.randomUUID();
        InstitutionalEmailPolicy policy = policy(organizationId, List.of());

        assertThat(policy.isAllowed("ana@gmail.com", organizationId)).isTrue();
        assertThat(policy.isAllowed("ana@", organizationId)).isTrue();
    }

    @Test
    void a_restricted_policy_returns_the_existing_email_problem_type() {
        UUID organizationId = UUID.randomUUID();
        InstitutionalEmailPolicy policy = policy(organizationId, List.of("frc.utn.edu.ar"));

        assertThatThrownBy(() -> policy.validate("ana@gmail.com", organizationId))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED));
    }

    @Test
    void unavailable_backoffice_without_a_last_good_value_returns_503() {
        UUID organizationId = UUID.randomUUID();
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        when(client.fetchDomainParameter(organizationId)).thenReturn(Optional.empty());
        InstitutionalEmailPolicy policy = new InstitutionalEmailPolicy(
                new InstitutionalDomainsProvider(client, Duration.ofSeconds(60), Duration.ofMinutes(5), Clock.systemUTC()));

        assertThatThrownBy(() -> policy.validate("ana@gmail.com", organizationId))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getStatus().value()).isEqualTo(503));
    }

    private static InstitutionalEmailPolicy policy(UUID organizationId, List<String> domains) {
        BackofficeParameterClient client = mock(BackofficeParameterClient.class);
        when(client.fetchDomainParameter(organizationId)).thenReturn(Optional.of(new ParameterValue(domains, 1)));
        return new InstitutionalEmailPolicy(new InstitutionalDomainsProvider(
                client, Duration.ofSeconds(60), Duration.ofMinutes(5), Clock.systemUTC()));
    }
}

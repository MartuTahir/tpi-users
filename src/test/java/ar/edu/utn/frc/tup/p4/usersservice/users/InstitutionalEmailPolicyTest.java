package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstitutionalEmailPolicyTest {

    private static InstitutionalEmailPolicy policy(String... domains) {
        RegistrationProperties properties =
                new RegistrationProperties(List.of(domains), java.time.Duration.ofDays(7));
        return new InstitutionalEmailPolicy(new InstitutionalDomainsProvider(properties));
    }

    @Test
    void accepts_an_address_on_a_configured_domain() {
        assertThat(policy("frc.utn.edu.ar").isAllowed("ana@frc.utn.edu.ar")).isTrue();
    }

    @Test
    void domain_match_is_case_insensitive_and_ignores_config_surroundings() {
        assertThat(policy("frc.utn.edu.ar").isAllowed("ana@FRC.UTN.EDU.AR")).isTrue();
        assertThat(policy(" frc.utn.edu.ar ").isAllowed("ana@frc.utn.edu.ar")).isTrue();
        assertThat(policy("@frc.utn.edu.ar").isAllowed("ana@frc.utn.edu.ar")).isTrue();
    }

    @Test
    void accepts_any_of_the_configured_domains() {
        assertThat(policy("frc.utn.edu.ar", "utn.edu.ar").isAllowed("ana@utn.edu.ar")).isTrue();
    }

    @Test
    void rejects_a_foreign_domain() {
        assertThat(policy("frc.utn.edu.ar").isAllowed("ana@gmail.com")).isFalse();
    }

    @Test
    void rejects_an_address_with_no_usable_domain() {
        assertThat(policy("frc.utn.edu.ar").isAllowed("ana@")).isFalse();
        assertThat(policy("frc.utn.edu.ar").isAllowed("ana")).isFalse();
        assertThat(policy("frc.utn.edu.ar").isAllowed(null)).isFalse();
    }

    @Test
    void validate_throws_email_not_whitelisted_for_a_foreign_domain() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").validate("ana@gmail.com"))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.EMAIL_NOT_WHITELISTED);
    }

    @Test
    void organization_policy_keeps_tup_restricted_and_leaves_uba_unrestricted_until_configured() {
        OrganizationRepository organizations = mock(OrganizationRepository.class);
        UUID tupId = UUID.randomUUID();
        UUID ubaId = UUID.randomUUID();
        Organization tup = organization("tup");
        tup.replaceAllowedEmailDomains(Set.of("frc.utn.edu.ar"));
        Organization uba = organization("uba");
        when(organizations.findById(tupId)).thenReturn(Optional.of(tup));
        when(organizations.findById(ubaId)).thenReturn(Optional.of(uba));
        InstitutionalEmailPolicy scoped = new InstitutionalEmailPolicy(organizations,
                new InstitutionalDomainsProvider(new RegistrationProperties(List.of("frc.utn.edu.ar"),
                        java.time.Duration.ofDays(7))));

        assertThat(scoped.isAllowed("ana@frc.utn.edu.ar", tupId)).isTrue();
        assertThat(scoped.isAllowed("ana@gmail.com", tupId)).isFalse();
        assertThat(scoped.isAllowed("ana@gmail.com", ubaId)).isTrue();
    }

    @Test
    void organization_policy_uses_exact_domain_membership_and_same_problem_type() {
        OrganizationRepository organizations = mock(OrganizationRepository.class);
        UUID organizationId = UUID.randomUUID();
        UUID otherOrganizationId = UUID.randomUUID();
        Organization organization = organization("restricted");
        organization.replaceAllowedEmailDomains(Set.of("eng.uba.edu.ar"));
        Organization otherOrganization = organization("other");
        otherOrganization.replaceAllowedEmailDomains(Set.of("other.edu.ar"));
        when(organizations.findById(organizationId)).thenReturn(Optional.of(organization));
        when(organizations.findById(otherOrganizationId)).thenReturn(Optional.of(otherOrganization));
        InstitutionalEmailPolicy scoped = new InstitutionalEmailPolicy(organizations,
                new InstitutionalDomainsProvider(new RegistrationProperties(List.of("frc.utn.edu.ar"),
                        java.time.Duration.ofDays(7))));

        assertThat(scoped.isAllowed("ana@eng.uba.edu.ar", organizationId)).isTrue();
        assertThat(scoped.isAllowed("ana@noteng.uba.edu.ar", organizationId)).isFalse();
        assertThat(scoped.isAllowed("ana@eng.uba.edu.ar", otherOrganizationId)).isFalse();
        assertThatThrownBy(() -> scoped.validate("ana@frc.utn.edu.ar", organizationId))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.EMAIL_NOT_WHITELISTED);
    }

    private static Organization organization(String slug) {
        return Organization.create(slug + "-org", slug);
    }
}

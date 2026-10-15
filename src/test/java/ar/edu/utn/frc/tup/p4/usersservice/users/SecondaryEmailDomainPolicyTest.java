package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A backup address may not be the account email, an institutional domain, or a
 * subdomain of one. The domains come from the provider.
 */
class SecondaryEmailDomainPolicyTest {

    private static SecondaryEmailDomainPolicy policy(String... domains) {
        return new SecondaryEmailDomainPolicy(new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of(domains), Duration.ofDays(7))));
    }

    @Test
    void an_institutional_domain_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@frc.utn.edu.ar", "x@gmail.com"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void a_subdomain_of_an_institutional_domain_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@mail.frc.utn.edu.ar", "x@gmail.com"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void the_account_email_itself_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@gmail.com", "ana@gmail.com"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void an_address_without_an_at_sign_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("sin-arroba", "x@gmail.com"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void an_address_ending_in_an_at_sign_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@", "x@gmail.com"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void a_foreign_domain_is_accepted() {
        assertThatCode(() -> policy("frc.utn.edu.ar").reject("ana@gmail.com", "x@gmail.com"))
                .doesNotThrowAnyException();
    }

    @Test
    void a_domain_that_only_ends_like_an_institutional_one_is_accepted() {
        assertThatCode(() -> policy("utn.edu.ar").reject("ana@notutn.edu.ar", "x@gmail.com"))
                .doesNotThrowAnyException();
    }
}

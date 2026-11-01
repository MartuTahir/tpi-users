package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A backup address may not be the account email, an institutional domain, or a
 * subdomain of one. The domains are the secondary-email list, not the registration one.
 */
class SecondaryEmailDomainPolicyTest {
    private static final UUID ORGANIZATION_ID = UUID.randomUUID();

    private static SecondaryEmailDomainPolicy policy(String... domains) {
        return new SecondaryEmailDomainPolicy(InstitutionalDomainPolicyFixtures.provider(ORGANIZATION_ID, domains));
    }

    @Test
    void an_institutional_domain_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@frc.utn.edu.ar", "x@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void a_subdomain_of_an_institutional_domain_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@mail.frc.utn.edu.ar", "x@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void the_account_email_itself_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@gmail.com", "ana@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void an_address_without_an_at_sign_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("sin-arroba", "x@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void an_address_ending_in_an_at_sign_is_rejected() {
        assertThatThrownBy(() -> policy("frc.utn.edu.ar").reject("ana@", "x@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void a_foreign_domain_is_accepted() {
        assertThatCode(() -> policy("frc.utn.edu.ar").reject("ana@gmail.com", "x@gmail.com", ORGANIZATION_ID))
                .doesNotThrowAnyException();
    }

    @Test
    void a_domain_that_only_ends_like_an_institutional_one_is_accepted() {
        assertThatCode(() -> policy("utn.edu.ar").reject("ana@notutn.edu.ar", "x@gmail.com", ORGANIZATION_ID))
                .doesNotThrowAnyException();
    }

    @Test
    void a_gmail_address_is_accepted_even_when_gmail_may_self_register() {
        // Registration may list gmail.com; the secondary list is a separate one.
        assertThatCode(() -> policy("frc.utn.edu.ar").reject("ana@gmail.com", "alumno@frc.utn.edu.ar", ORGANIZATION_ID))
                .doesNotThrowAnyException();
    }

    @Test
    void the_domains_are_trimmed_lowercased_and_may_carry_an_at_sign() {
        assertThatThrownBy(() -> policy(" @FRC.utn.edu.ar ").reject("ana@frc.utn.edu.ar", "x@gmail.com", ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void invalid_domain_spellings_are_ignored_after_the_backoffice_value_is_normalized() {
        for (String written : List.of(".frc.utn.edu.ar", "*.frc.utn.edu.ar", "frc.utn.edu.ar.")) {
            assertThatCode(() -> policy(written).reject("ana@frc.utn.edu.ar", "x@gmail.com", ORGANIZATION_ID))
                    .doesNotThrowAnyException();
        }
    }
}

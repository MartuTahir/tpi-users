package ar.edu.utn.frc.tup.p4.usersservice.users;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure rules for organization email domains: normalization, validation and extraction. */
class EmailDomainsTest {

    @Test
    void normalize_trims_lowercases_deduplicates_and_sorts() {
        assertThat(EmailDomains.normalize(List.of(" UTN.edu.ar ", "alpha.com", "utn.EDU.ar", "ALPHA.com")))
                .containsExactly("alpha.com", "utn.edu.ar");
    }

    @Test
    void normalize_keeps_a_leading_at_sign_so_validation_can_reject_it() {
        assertThat(EmailDomains.normalize(List.of("@utn.edu.ar"))).containsExactly("@utn.edu.ar");
    }

    @Test
    void normalize_of_null_collection_is_empty() {
        assertThat(EmailDomains.normalize(null)).isEmpty();
    }

    @Test
    void normalize_keeps_a_null_entry_and_sorts_it_last() {
        assertThat(EmailDomains.normalize(Arrays.asList("b.com", null, "a.com", null)))
                .containsExactly("a.com", "b.com", null);
    }

    @Test
    void normalizePolicy_strips_exactly_one_leading_at_sign() {
        assertThat(EmailDomains.normalizePolicy(List.of("@Utn.edu.ar", "utn.edu.ar", " @@x.com ")))
                .containsExactly("@x.com", "utn.edu.ar");
    }

    @Test
    void normalizePolicy_of_null_collection_is_empty() {
        assertThat(EmailDomains.normalizePolicy(null)).isEmpty();
    }

    @Test
    void normalizePolicy_keeps_null_entries_last() {
        List<String> input = new ArrayList<>();
        input.add(null);
        input.add("@b.com");
        input.add("a.com");
        assertThat(EmailDomains.normalizePolicy(input)).containsExactly("a.com", "b.com", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"utn.edu.ar", "a.co", "sub-domain.example.com", "x1.y2.z3.org", "UPPER.CASE.COM",
            "xn--bcher-kva.example"})
    void valid_accepts_multi_label_dns_domains(String domain) {
        assertThat(EmailDomains.valid(domain)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"localhost", "@utn.edu.ar", "*.utn.edu.ar", "-bad.com", "bad-.com", "a..b.com",
            "a b.com", "utn.edu.ar.", "under_score.com", "user@utn.edu.ar"})
    void valid_rejects_single_labels_wildcards_and_malformed_hosts(String domain) {
        assertThat(EmailDomains.valid(domain)).isFalse();
    }

    @Test
    void valid_enforces_the_63_character_label_limit() {
        assertThat(EmailDomains.valid("a".repeat(63) + ".com")).isTrue();
        assertThat(EmailDomains.valid("a".repeat(64) + ".com")).isFalse();
    }

    @Test
    void valid_enforces_the_253_character_total_limit() {
        String label = "a".repeat(61);
        String atLimit = String.join(".", label, label, label, label, "a".repeat(253 - 4 * 62));
        assertThat(atLimit).hasSize(EmailDomains.MAX_DOMAIN_LENGTH);
        assertThat(EmailDomains.valid(atLimit)).isTrue();
        assertThat(EmailDomains.valid(atLimit + "a")).isFalse();
    }

    @Test
    void fromEmail_returns_the_lowercase_domain() {
        assertThat(EmailDomains.fromEmail("Ana@UTN.edu.ar")).isEqualTo("utn.edu.ar");
    }

    @Test
    void fromEmail_uses_the_last_at_sign() {
        assertThat(EmailDomains.fromEmail("\"a@b\"@example.com")).isEqualTo("example.com");
    }

    @Test
    void fromEmail_trims_whitespace_after_the_at_sign() {
        assertThat(EmailDomains.fromEmail("ana@ utn.edu.ar ")).isEqualTo("utn.edu.ar");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"no-at-sign", "trailing@"})
    void fromEmail_returns_null_when_there_is_no_domain(String email) {
        assertThat(EmailDomains.fromEmail(email)).isNull();
    }

    @Test
    void fromEmail_returns_null_when_the_domain_is_only_whitespace() {
        assertThat(EmailDomains.fromEmail("blank@   ")).isNull();
    }
}

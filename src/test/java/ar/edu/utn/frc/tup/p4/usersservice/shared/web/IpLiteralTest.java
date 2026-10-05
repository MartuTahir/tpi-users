package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** HU #4068 - only real IP literals are accepted, and never through DNS. */
class IpLiteralTest {

    @Test
    void real_ipv4_addresses_are_accepted() {
        for (String ip : new String[] {"0.0.0.0", "8.8.8.8", "203.0.113.7", "255.255.255.255", " 10.0.0.1 "}) {
            assertThat(IpLiteral.parse(ip)).as(ip).isNotNull();
        }
    }

    @Test
    void real_ipv6_addresses_are_accepted() {
        for (String ip : new String[] {"::1", "2001:db8::1", "fe80::1", "::ffff:1.2.3.4",
                "2001:0db8:0000:0000:0000:0000:0000:0001"}) {
            assertThat(IpLiteral.parse(ip)).as(ip).isNotNull();
        }
    }

    @Test
    void text_that_only_looks_like_an_ip_is_refused() {
        for (String text : new String[] {"999.999.999.999", "256.1.1.1", "1.2.3", "1.2.3.4.5", "1.2", "..",
                "deadbeef", "cafe", "ab.cd", "::::", "1:2:3:4:5:6:7:8:9", "1.2.3.4:8080", "01.2.3.4",
                "fe80::1%eth0", "[::1]"}) {
            assertThat(IpLiteral.parse(text)).as(text).isNull();
        }
    }

    @Test
    void host_names_and_markup_are_refused_without_a_dns_lookup() {
        for (String text : new String[] {"example.com", "localhost", "<script>alert(1)</script>", "1.2.3.4; DROP"}) {
            assertThat(IpLiteral.parse(text)).as(text).isNull();
        }
    }

    @Test
    void empty_blank_null_and_oversized_text_is_refused() {
        assertThat(IpLiteral.parse(null)).isNull();
        assertThat(IpLiteral.parse("")).isNull();
        assertThat(IpLiteral.parse("   ")).isNull();
        assertThat(IpLiteral.parse("1".repeat(60))).isNull();
    }

    @Test
    void the_canonical_form_is_dotted_for_ipv4_and_expanded_for_ipv6() {
        assertThat(IpLiteral.canonical(IpLiteral.parse(" 203.0.113.7 "))).isEqualTo("203.0.113.7");
        assertThat(IpLiteral.canonical(IpLiteral.parse("2001:db8::1"))).isEqualTo("2001:db8:0:0:0:0:0:1");
    }
}

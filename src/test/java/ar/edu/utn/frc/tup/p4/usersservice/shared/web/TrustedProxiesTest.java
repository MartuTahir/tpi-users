package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HU #4068 - which peers are believed when they forward a client address. */
class TrustedProxiesTest {

    private static boolean trusts(TrustedProxies proxies, String ip) {
        return proxies.contains(IpLiteral.parse(ip));
    }

    @Test
    void a_slash_12_range_is_matched_bit_by_bit() {
        TrustedProxies proxies = TrustedProxies.parse("172.16.0.0/12");

        assertThat(trusts(proxies, "172.16.0.1")).isTrue();
        assertThat(trusts(proxies, "172.18.0.5")).isTrue();
        assertThat(trusts(proxies, "172.31.255.255")).isTrue();
        assertThat(trusts(proxies, "172.32.0.1")).isFalse();
        assertThat(trusts(proxies, "172.15.255.255")).isFalse();
        assertThat(trusts(proxies, "10.0.0.1")).isFalse();
    }

    @Test
    void a_slash_22_range_that_does_not_end_on_a_byte_is_exact() {
        TrustedProxies proxies = TrustedProxies.parse("10.1.4.0/22");

        assertThat(trusts(proxies, "10.1.7.255")).isTrue();
        assertThat(trusts(proxies, "10.1.8.0")).isFalse();
        assertThat(trusts(proxies, "10.1.3.255")).isFalse();
    }

    @Test
    void a_bare_address_is_a_single_host() {
        TrustedProxies proxies = TrustedProxies.parse("127.0.0.1");

        assertThat(trusts(proxies, "127.0.0.1")).isTrue();
        assertThat(trusts(proxies, "127.0.0.2")).isFalse();
    }

    @Test
    void ipv6_ranges_work_and_never_match_ipv4() {
        TrustedProxies proxies = TrustedProxies.parse("::1/128,2001:db8::/32");

        assertThat(trusts(proxies, "::1")).isTrue();
        assertThat(trusts(proxies, "2001:db8:abcd::7")).isTrue();
        assertThat(trusts(proxies, "2001:db9::1")).isFalse();
        assertThat(trusts(proxies, "127.0.0.1")).isFalse();
    }

    @Test
    void several_entries_with_spaces_are_all_honoured() {
        TrustedProxies proxies = TrustedProxies.parse(" 172.16.0.0/12 , 127.0.0.1/32 ");

        assertThat(trusts(proxies, "172.20.1.1")).isTrue();
        assertThat(trusts(proxies, "127.0.0.1")).isTrue();
    }

    @Test
    void blank_or_null_trusts_nobody() {
        assertThat(trusts(TrustedProxies.parse(""), "127.0.0.1")).isFalse();
        assertThat(trusts(TrustedProxies.parse(null), "127.0.0.1")).isFalse();
    }

    @Test
    void a_malformed_entry_stops_the_service_instead_of_being_ignored() {
        for (String bad : new String[] {"not-an-ip", "172.16.0.0/33", "172.16.0.0/abc", "172.16.0.0/-1", "1.2.3/8"}) {
            assertThatThrownBy(() -> TrustedProxies.parse(bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}

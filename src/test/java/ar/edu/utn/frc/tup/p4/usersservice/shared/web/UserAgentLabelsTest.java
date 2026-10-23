package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** DEC-56: the one parser the trusted devices use to label and to compare operating systems. */
class UserAgentLabelsTest {

    @Test
    void a_windows_chrome_is_labelled_and_compared_by_its_os() {
        var labels = UserAgentLabels.parse("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/126.0 Safari/537.36");

        assertThat(labels.device()).isEqualTo("Windows");
        assertThat(labels.browser()).isEqualTo("Chrome");
        assertThat(labels.osFamily()).isEqualTo("Windows");
    }

    @Test
    void edge_is_not_mistaken_for_chrome_and_a_mac_is_macos() {
        var labels = UserAgentLabels.parse("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
                + "AppleWebKit/537.36 Chrome/126.0 Safari/537.36 Edg/126.0");

        assertThat(labels.browser()).isEqualTo("Edge");
        assertThat(labels.osFamily()).isEqualTo("macOS");
    }

    @Test
    void a_missing_or_unknown_header_says_unknown_and_never_throws() {
        assertThat(UserAgentLabels.parse(null)).isEqualTo(new UserAgentLabels("Unknown", "Unknown", "Unknown"));
        assertThat(UserAgentLabels.parse("curl/8.0").osFamily()).isEqualTo(UserAgentLabels.UNKNOWN);
    }
}

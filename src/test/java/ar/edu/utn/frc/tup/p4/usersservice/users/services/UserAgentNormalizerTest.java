package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link UserAgentNormalizer}.
 */
class UserAgentNormalizerTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 | Chrome  | Windows",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:130.0) Gecko/20100101 Firefox/130.0                               | Firefox | Windows",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1 | Safari  | Mac OS X",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0      | Edge    | Windows",
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/130.0.0.0 Safari/537.36 OPR/114.0.0.0                 | Opera   | Linux",
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36               | Chrome  | Android",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1 | Safari | iOS",
        "Mozilla/5.0 (iPad; CPU OS 18_1 like Mac OS X) AppleWebKit/605.1.15 CriOS/131.0.0.0 Mobile/15E148 Safari/604.1   | Chrome  | iOS",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 FxiOS/132.0 Mobile/15E148 Safari/605.1 | Firefox | iOS",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 EdgiOS/131.0 Mobile/15E148 Safari/605.1 | Edge | iOS",
        "curl/8.7.1                                                                                                      | Other   | Other"
    })
    void normalizes_real_user_agents_into_browser_and_os_families(
            String userAgent, String expectedBrowser, String expectedOs) {
        assertThat(UserAgentNormalizer.getBrowserFamily(userAgent)).isEqualTo(expectedBrowser);
        assertThat(UserAgentNormalizer.getOsFamily(userAgent)).isEqualTo(expectedOs);
    }

    @Test
    void null_and_blank_user_agents_normalize_to_unknown() {
        assertThat(UserAgentNormalizer.getBrowserFamily(null)).isEqualTo("Unknown");
        assertThat(UserAgentNormalizer.getOsFamily(null)).isEqualTo("Unknown");
        assertThat(UserAgentNormalizer.getBrowserFamily("   ")).isEqualTo("Unknown");
        assertThat(UserAgentNormalizer.getOsFamily("")).isEqualTo("Unknown");
    }

    @Test
    void minor_browser_updates_produce_the_same_family() {
        String ff130 = "Mozilla/5.0 (X11; Linux x86_64; rv:130.0) Gecko/20100101 Firefox/130.0";
        String ff131 = "Mozilla/5.0 (X11; Linux x86_64; rv:131.0) Gecko/20100101 Firefox/131.0";

        assertThat(UserAgentNormalizer.getBrowserFamily(ff130))
                .isEqualTo(UserAgentNormalizer.getBrowserFamily(ff131))
                .isEqualTo("Firefox");
        assertThat(UserAgentNormalizer.getOsFamily(ff130))
                .isEqualTo(UserAgentNormalizer.getOsFamily(ff131))
                .isEqualTo("Linux");
    }
}

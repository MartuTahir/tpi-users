package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** DEC-56: the limit starts at 5, accepts only 0-10 and keeps the last good value. */
class TrustedDeviceLimitProviderTest {

    private final TrustedDeviceLimitProvider limit = new TrustedDeviceLimitProvider(
            new TrustedDeviceProperties(Duration.ofDays(10), 5, 10, Duration.ofHours(48),
                    Duration.ofSeconds(10), "PAR-99"));

    @Test
    void it_starts_at_the_default_and_is_allowed() {
        assertThat(limit.maxDevices()).isEqualTo(5);
        assertThat(limit.allowed()).isTrue();
        assertThat(limit.backofficeKey()).isEqualTo("PAR-99");
    }

    @Test
    void a_valid_value_replaces_the_default_and_zero_turns_the_feature_off() {
        limit.reconcile(new IntegerParameterValue(2, 1));
        assertThat(limit.maxDevices()).isEqualTo(2);

        limit.reconcile(new IntegerParameterValue(0, 2));
        assertThat(limit.maxDevices()).isZero();
        assertThat(limit.allowed()).isFalse();
    }

    @Test
    void raising_the_limit_to_the_ceiling_is_accepted() {
        limit.reconcile(new IntegerParameterValue(10, 1));
        assertThat(limit.maxDevices()).isEqualTo(10);
    }

    @Test
    void values_out_of_range_are_discarded_and_the_last_good_one_stays() {
        limit.reconcile(new IntegerParameterValue(3, 1));

        assertThat(limit.reconcile(new IntegerParameterValue(11, 2))).isFalse();
        assertThat(limit.reconcile(new IntegerParameterValue(-1, 3))).isFalse();
        assertThat(limit.reconcile(new IntegerParameterValue(1000, 4))).isFalse();

        assertThat(limit.maxDevices()).isEqualTo(3);
        assertThat(limit.version()).isEqualTo(1);
    }

    @Test
    void a_lower_version_only_applies_when_a_second_read_confirms_it() {
        limit.reconcile(new IntegerParameterValue(4, 5));

        assertThat(limit.reconcile(new IntegerParameterValue(1, 2))).isTrue();
        assertThat(limit.maxDevices()).isEqualTo(4);

        assertThat(limit.reconcile(new IntegerParameterValue(1, 2))).isFalse();
        assertThat(limit.maxDevices()).isEqualTo(1);
        assertThat(limit.version()).isEqualTo(2);
    }
}

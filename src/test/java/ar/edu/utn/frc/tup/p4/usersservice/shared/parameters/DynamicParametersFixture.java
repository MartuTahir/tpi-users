package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;

import java.time.Duration;
import java.util.List;

/** Builds {@link DynamicParameters} from launch lifetimes, for tests that only need those. */
public final class DynamicParametersFixture {

    private static final int LIMIT = 100;
    private static final int DEVICE_IDS = 50;

    private DynamicParametersFixture() {
    }

    /**
     * @return parameters whose launch values are the catalog's factory defaults
     */
    public static DynamicParameters defaults() {
        return of(Duration.ofDays(7), Duration.ofDays(7), Duration.ofHours(168),
                Duration.ofDays(365), Duration.ofDays(7));
    }

    /**
     * @param refresh launch refresh token lifetime
     * @param invitation launch student invitation lifetime
     * @param staff launch staff invitation lifetime
     * @param deviceRetention launch device history retention
     * @param whitelist launch whitelist request lifetime
     * @return parameters answering those lifetimes until Backoffice says otherwise
     */
    public static DynamicParameters of(Duration refresh, Duration invitation, Duration staff,
                                       Duration deviceRetention, Duration whitelist) {
        return new DynamicParameters(
                new JwtProperties("issuer", Duration.ofMinutes(15), refresh, Duration.ofMinutes(5),
                        Duration.ofHours(1), "key", "keys", "kid", Duration.ofSeconds(30)),
                new RegistrationProperties(List.of("frc.utn.edu.ar"), invitation),
                new StaffInvitationProperties(staff, null, null),
                new DeviceHistoryProperties(deviceRetention, deviceRetention, DEVICE_IDS),
                new WhitelistRequestProperties(whitelist, Duration.ofMinutes(5), Duration.ofMinutes(4), LIMIT,
                        false));
    }
}

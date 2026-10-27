package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalogDeclaredPayload.ParameterCatalogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The {@code t01.*} parameters Backoffice can change, held in memory. Like the trusted-device
 * limit, a value is overlaid only with what an authenticated Backoffice read answered, never
 * with the content of an event. Until a valid value arrives the launch configuration answers,
 * so the service never depends on Backoffice being up. A value out of its declared range is
 * ignored, and so is a read that got no answer: whatever was applied last stays, because an
 * unanswered read is also what a Backoffice outage looks like.
 *
 * <p>A lower version (a raced read or a reset Backoffice) applies only when the next read
 * answers the same value. A change applies to what is created or renewed from then on; nothing
 * already stored is rewritten.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class DynamicParameters {

    /** Logs ignored values; the parameter is not a secret but is not echoed either. */
    private static final Logger LOG = LoggerFactory.getLogger(DynamicParameters.class);

    /** The valid range of each key, read once from the catalog so a malformed entry fails at startup. */
    private static final Map<String, Range> RANGES = ParameterCatalog.ENTRIES.stream()
            .collect(Collectors.toUnmodifiableMap(ParameterCatalogEntry::paramKey, DynamicParameters::rangeOf));

    /** The keys this service reads, in the order the catalog declares them. */
    private static final List<String> TRACKED_KEYS = ParameterCatalog.ENTRIES.stream()
            .map(ParameterCatalogEntry::paramKey).toList();

    /** What is applied now, by key. */
    private final Map<String, IntegerParameterValue> applied = new ConcurrentHashMap<>();

    /** A lower read waiting for a matching read to confirm it, by key. */
    private final Map<String, IntegerParameterValue> pending = new ConcurrentHashMap<>();

    /** Launch configuration of the refresh token lifetime. */
    private final Duration launchRefreshTtl;

    /** Launch configuration of the student invitation code lifetime. */
    private final Duration launchInvitationTtl;

    /** Launch configuration of the staff invitation lifetime. */
    private final Duration launchStaffInvitationTtl;

    /** Launch configuration of the device history retention. */
    private final Duration launchDeviceRetention;

    /** Launch configuration of the whitelist request lifetime. */
    private final Duration launchWhitelistExpiration;

    /**
     * @param jwt launch refresh token lifetime
     * @param registration launch student invitation lifetime
     * @param staffInvitations launch staff invitation lifetime
     * @param deviceHistory launch device history retention
     * @param whitelist launch whitelist request lifetime
     */
    public DynamicParameters(JwtProperties jwt, RegistrationProperties registration,
                             StaffInvitationProperties staffInvitations,
                             DeviceHistoryProperties deviceHistory, WhitelistRequestProperties whitelist) {
        this.launchRefreshTtl = jwt.refreshTtl();
        this.launchInvitationTtl = registration.invitationTtl();
        this.launchStaffInvitationTtl = staffInvitations.ttl();
        this.launchDeviceRetention = deviceHistory.retention();
        this.launchWhitelistExpiration = whitelist.expirationTtl();
    }

    /**
     * @return the Backoffice keys of the parameters this service reads
     */
    public List<String> keys() {
        return TRACKED_KEYS;
    }

    /**
     * @param key a Backoffice parameter key
     * @return whether this service reads the key
     */
    public boolean tracks(String key) {
        return key != null && TRACKED_KEYS.contains(key);
    }

    /** @return how long a refresh token, and the session it renews, lives */
    public Duration refreshTtl() {
        return days(ParameterCatalog.JWT_REFRESH_TTL_DAYS, launchRefreshTtl);
    }

    /** @return how long a student invitation code lives */
    public Duration invitationTtl() {
        return days(ParameterCatalog.REGISTRATION_INVITATION_TTL_DAYS, launchInvitationTtl);
    }

    /** @return how long a staff invitation lives */
    public Duration staffInvitationTtl() {
        return of(ParameterCatalog.STAFF_INVITATION_TTL_HOURS, Duration::ofHours, launchStaffInvitationTtl);
    }

    /** @return how long a browser-to-user pair is kept after its last login */
    public Duration deviceHistoryRetention() {
        return days(ParameterCatalog.DEVICE_HISTORY_RETENTION_DAYS, launchDeviceRetention);
    }

    /** @return how long a new whitelist request has to be resolved */
    public Duration whitelistRequestExpiration() {
        return days(ParameterCatalog.WHITELIST_REQUEST_EXPIRATION_DAYS, launchWhitelistExpiration);
    }

    /**
     * Aligns one parameter with what Backoffice answered.
     *
     * @param key the Backoffice parameter key; an untracked key is ignored
     * @param fetched the value and version Backoffice answered
     * @return whether a lower read is now waiting for a confirming read
     */
    public synchronized boolean reconcile(String key, IntegerParameterValue fetched) {
        if (!tracks(key)) {
            return false;
        }
        if (!withinRange(key, fetched.value())) {
            LOG.warn("DYNAMIC_PARAMETER_IGNORED key={} reason=out-of-range version={}", key, fetched.version());
            return false;
        }
        IntegerParameterValue current = applied.get(key);
        if (current != null && fetched.version() < current.version() && !fetched.equals(pending.get(key))) {
            pending.put(key, fetched);
            return true;
        }
        applied.put(key, fetched);
        pending.remove(key);
        return false;
    }

    private Duration days(String key, Duration launch) {
        return of(key, Duration::ofDays, launch);
    }

    private Duration of(String key, Function<Long, Duration> unit, Duration launch) {
        IntegerParameterValue value = applied.get(key);
        return value == null ? launch : unit.apply((long) value.value());
    }

    private static boolean withinRange(String key, int value) {
        Range range = RANGES.get(key);
        return range != null && value >= range.min() && value <= range.max();
    }

    private static Range rangeOf(ParameterCatalogEntry entry) {
        Map<?, ?> rules = (Map<?, ?>) entry.validationRules();
        return new Range((Integer) rules.get("min"), (Integer) rules.get("max"));
    }

    /**
     * Valid values of one parameter, both ends included.
     *
     * @param min smallest valid value
     * @param max largest valid value
     */
    private record Range(int min, int max) {
    }
}

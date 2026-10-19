package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * DEC-56: the maximum number of trusted devices per user. The value belongs to Backoffice;
 * this class only holds the last good one. It starts at the launch default (5) and is
 * overlaid only with values read from the Backoffice parameter, never from an event.
 *
 * <p>Valid means an integer in {@code [0, 10]} (0 turns the feature off). Anything else is
 * discarded and the last good value stays. A lower version (a raced read or a reset
 * Backoffice) applies only when the next read answers the same value, like the
 * institutional domains.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TrustedDeviceLimitProvider {

    /** Smallest valid limit: the feature is off. */
    public static final int MIN = 0;

    /** Largest valid limit, and the hard ceiling of the store. */
    public static final int MAX = 10;

    /** Logs ignored values; the parameter is not a secret but is not echoed either. */
    private static final Logger LOG = LoggerFactory.getLogger(TrustedDeviceLimitProvider.class);

    /** Current limit; starts as the launch default. */
    private volatile int current;

    /** Version of the value currently applied; 0 means the default only. */
    private volatile int currentVersion;

    /** No lower read is waiting; never equal to a real read. */
    private static final IntegerParameterValue NONE = new IntegerParameterValue(-1, -1);

    /** Backoffice key of the parameter; blank means it is never read. */
    private final String key;

    /** A lower read waiting for a matching read to confirm it. */
    private IntegerParameterValue pending = NONE;

    /**
     * @param properties launch configuration holding the default
     */
    public TrustedDeviceLimitProvider(TrustedDeviceProperties properties) {
        this.key = properties.backofficeKey();
        this.current = Math.max(MIN, Math.min(MAX, properties.defaultMaxDevices()));
    }

    /**
     * @return the maximum trusted devices per user; 0 means the feature is off
     */
    public int maxDevices() {
        return current;
    }

    /**
     * @return whether a device can be remembered at all
     */
    public boolean allowed() {
        return current > 0;
    }

    /**
     * @return the Backoffice key to read, or blank when the limit is never read
     */
    public String backofficeKey() {
        return key;
    }

    /**
     * @return the version of the value currently applied
     */
    public int version() {
        return currentVersion;
    }

    /**
     * Aligns the cache with Backoffice.
     *
     * @param fetched the value and version Backoffice answered
     * @return whether a lower read is now waiting for a confirming read
     */
    public synchronized boolean reconcile(IntegerParameterValue fetched) {
        if (fetched.value() < MIN || fetched.value() > MAX) {
            LOG.warn("TRUSTED_DEVICE_LIMIT_IGNORED reason=out-of-range version={}", fetched.version());
            return false;
        }
        if (fetched.version() < currentVersion && !fetched.equals(pending)) {
            pending = fetched;
            return true;
        }
        current = fetched.value();
        currentVersion = fetched.version();
        pending = NONE;
        return false;
    }
}

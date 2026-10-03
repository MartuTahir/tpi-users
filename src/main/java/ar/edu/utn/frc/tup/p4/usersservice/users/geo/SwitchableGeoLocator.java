package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@link GeoLocator} the rest of the service sees. It delegates to a real
 * locator that can be replaced while the service runs, so a database
 * downloaded after startup (or renewed a month later) takes effect with no
 * restart and with no lookup ever seeing a half-loaded file.
 */
// release() closes the previous locator; PMD cannot see it past getAndSet().
@SuppressWarnings("PMD.CloseResource")
public class SwitchableGeoLocator implements GeoLocator, Closeable {

    /** Logger; never receives an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(SwitchableGeoLocator.class);

    /** What lookups go to right now. */
    private final AtomicReference<GeoLocator> current;

    /** @param initial the locator to start with, e.g. one that resolves nothing */
    public SwitchableGeoLocator(GeoLocator initial) {
        this.current = new AtomicReference<>(initial);
    }

    /**
     * @param ipAddress a textual IPv4 or IPv6 address
     * @return the place, as resolved by the current locator
     */
    @Override
    public GeoLocation locate(String ipAddress) {
        return current.get().locate(ipAddress);
    }

    /**
     * Makes {@code next} the active locator and releases the previous one.
     *
     * @param next the locator that serves lookups from now on
     */
    public void swap(GeoLocator next) {
        release(current.getAndSet(next));
    }

    /** Releases the active locator. */
    @Override
    public void close() {
        release(current.get());
    }

    private static void release(GeoLocator old) {
        if (old instanceof Closeable closeable) {
            try {
                closeable.close();
            } catch (IOException failure) {
                LOG.warn("GEO_CLOSE_FAILED cause={}", failure.getClass().getSimpleName());
            }
        }
    }
}

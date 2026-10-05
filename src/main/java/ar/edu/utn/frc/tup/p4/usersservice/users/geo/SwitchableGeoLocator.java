package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The {@link GeoLocator} the rest of the service sees. It delegates to a real
 * locator that can be replaced while the service runs, so a database
 * downloaded after startup (or renewed a month later) takes effect with no
 * restart and with no lookup ever seeing a half-loaded file.
 *
 * <p>Lookups share a read lock and a swap takes the write lock, so the previous
 * database is only closed once every lookup that was using it has finished:
 * closing it under a thread that is mid-lookup would fail that lookup and save
 * the login without its country and city.
 */
// release() closes the previous locator; PMD cannot see it past the swap.
@SuppressWarnings({"PMD.CloseResource", "PMD.CommentSize"})
public class SwitchableGeoLocator implements GeoLocator, Closeable {

    /** Logger; never receives an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(SwitchableGeoLocator.class);

    /** Lookups read the locator under the read lock; swapping and closing take the write lock. */
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    /** What lookups go to right now. Only changed under the write lock. */
    private GeoLocator current;

    /** @param initial the locator to start with, e.g. one that resolves nothing */
    public SwitchableGeoLocator(GeoLocator initial) {
        this.current = initial;
    }

    /**
     * @param ipAddress a textual IPv4 or IPv6 address
     * @return the place, as resolved by the current locator
     */
    @Override
    public GeoLocation locate(String ipAddress) {
        lock.readLock().lock();
        try {
            return current.locate(ipAddress);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Makes {@code next} the active locator and releases the previous one. Waits
     * for the lookups in progress on the previous one, so none is cut short.
     *
     * @param next the locator that serves lookups from now on
     */
    public void swap(GeoLocator next) {
        lock.writeLock().lock();
        try {
            GeoLocator previous = current;
            current = next;
            release(previous);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Releases the active locator. */
    @Override
    public void close() {
        lock.writeLock().lock();
        try {
            release(current);
        } finally {
            lock.writeLock().unlock();
        }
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

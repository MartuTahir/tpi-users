package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** HU #4068 - swapping the database while the service runs. */
class SwitchableGeoLocatorTest {

    /** A locator that records whether it was released. */
    private static final class Tracked implements GeoLocator, Closeable {
        private final AtomicBoolean closed = new AtomicBoolean();
        private final GeoLocation place;

        Tracked(GeoLocation place) {
            this.place = place;
        }

        @Override
        public GeoLocation locate(String ipAddress) {
            return place;
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    @Test
    void lookups_go_to_the_current_locator() {
        SwitchableGeoLocator locator = new SwitchableGeoLocator(ip -> GeoLocation.UNKNOWN);

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void after_a_swap_lookups_use_the_new_locator_and_the_old_one_is_released() {
        Tracked old = new Tracked(new GeoLocation("US", null));
        Tracked next = new Tracked(new GeoLocation("AR", "Córdoba"));
        SwitchableGeoLocator locator = new SwitchableGeoLocator(old);

        locator.swap(next);

        assertThat(locator.locate("8.8.8.8")).isEqualTo(new GeoLocation("AR", "Córdoba"));
        assertThat(old.closed).isTrue();
        assertThat(next.closed).isFalse();
    }

    @Test
    void closing_releases_the_active_locator() {
        Tracked active = new Tracked(GeoLocation.UNKNOWN);

        new SwitchableGeoLocator(active).close();

        assertThat(active.closed).isTrue();
    }

    @Test
    void a_swap_waits_for_the_lookup_in_progress_before_closing_the_old_locator() throws Exception {
        CountDownLatch lookupStarted = new CountDownLatch(1);
        CountDownLatch finishLookup = new CountDownLatch(1);
        AtomicBoolean closedMidLookup = new AtomicBoolean();
        class Slow implements GeoLocator, Closeable {
            private volatile boolean closed;

            @Override
            public GeoLocation locate(String ipAddress) {
                lookupStarted.countDown();
                try {
                    finishLookup.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                // A closed reader would fail here: that is the lookup that would be cut short.
                closedMidLookup.set(closed);
                return new GeoLocation("US", null);
            }

            @Override
            public void close() {
                closed = true;
            }
        }
        Slow old = new Slow();
        SwitchableGeoLocator locator = new SwitchableGeoLocator(old);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<GeoLocation> lookup = threads.submit(() -> locator.locate("8.8.8.8"));
            assertThat(lookupStarted.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> swap = threads.submit(() -> locator.swap(ip -> new GeoLocation("AR", null)));
            Thread.sleep(300);   // the swap is now waiting for the lookup, not closing under it
            assertThat(swap.isDone()).as("swap must wait for the lookup in progress").isFalse();
            assertThat(old.closed).isFalse();

            finishLookup.countDown();
            assertThat(lookup.get(5, TimeUnit.SECONDS).country()).isEqualTo("US");
            swap.get(5, TimeUnit.SECONDS);

            assertThat(closedMidLookup).isFalse();
            assertThat(old.closed).isTrue();
            assertThat(locator.locate("8.8.8.8").country()).isEqualTo("AR");
        } finally {
            threads.shutdownNow();
        }
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.junit.jupiter.api.Test;

import java.io.Closeable;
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
}

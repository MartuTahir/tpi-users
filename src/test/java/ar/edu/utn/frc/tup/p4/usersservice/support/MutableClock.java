package ar.edu.utn.frc.tup.p4.usersservice.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock a test can move, for code that depends on the 30 s TOTP step. */
public class MutableClock extends Clock {

    private volatile Instant now;

    /**
     * Starts the clock at a fixed instant.
     *
     * @param start the first instant it reports
     */
    public MutableClock(Instant start) {
        this.now = start;
    }

    /**
     * Moves the clock forward.
     *
     * @param amount how far
     */
    public void advance(Duration amount) {
        this.now = now.plus(amount);
    }

    /**
     * Sets the clock.
     *
     * @param instant the instant it reports from now on
     */
    public void set(Instant instant) {
        this.now = instant;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return now;
    }
}

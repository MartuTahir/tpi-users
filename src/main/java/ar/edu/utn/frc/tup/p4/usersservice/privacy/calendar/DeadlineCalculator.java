package ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Computes the legal deadline and the warning date of a data request.
 *
 * <p>ACCESS: 10 calendar days, warning on day 7. Everything else: 5 business
 * days of the organization calendar, warning on business day 3. The clock
 * that time of day.</p>
 */
public final class DeadlineCalculator {

    /** Calendar days to answer an access request. */
    public static final int ACCESS_DAYS = 10;
    /** Calendar day on which the access warning fires. */
    public static final int ACCESS_WARNING_DAY = 7;
    /** Business days to answer every other request. */
    public static final int OTHER_BUSINESS_DAYS = 5;
    /** Business day on which the warning fires for every other request. */
    public static final int OTHER_WARNING_BUSINESS_DAY = 3;

    /** Zone in which the organization counts its days. */
    private final ZoneId zone;

    /**
     * Result of a calculation.
     *
     * @param dueAt     legal deadline
     * @param warningAt when the reminder fires
     */
    public record Deadline(Instant dueAt, Instant warningAt) { }

    /** @param countingZone the zone in which the organization counts its days */
    public DeadlineCalculator(ZoneId countingZone) {
        this.zone = countingZone;
    }

    /**
     * @param type       request type
     * @param receivedAt declared reception of the request, not the load time
     * @param calendar   the organization's calendar
     * @return due and warning instants
     */
    public Deadline compute(DataRequestType type, Instant receivedAt, BusinessCalendar calendar) {
        ZonedDateTime start = receivedAt.atZone(zone);
        if (type.usesCalendarDays()) {
            return new Deadline(
                    start.plusDays(ACCESS_DAYS).toInstant(),
                    start.plusDays(ACCESS_WARNING_DAY).toInstant());
        }
        return new Deadline(
                addBusinessDays(start, OTHER_BUSINESS_DAYS, calendar).toInstant(),
                addBusinessDays(start, OTHER_WARNING_BUSINESS_DAY, calendar).toInstant());
    }

    /**
     * @param dueAt deadline
     * @param now   current instant
     * @return whether the deadline has passed
     */
    public static boolean isOverdue(Instant dueAt, Instant now) {
        return now.isAfter(dueAt);
    }

    /**
     * @param dueAt deadline
     * @param now   current instant
     * @return remaining time, never negative
     */
    public static Duration remaining(Instant dueAt, Instant now) {
        Duration left = Duration.between(now, dueAt);
        return left.isNegative() ? Duration.ZERO : left;
    }

    private static ZonedDateTime addBusinessDays(ZonedDateTime start, int days, BusinessCalendar calendar) {
        ZonedDateTime cursor = start;
        int remaining = days;
        while (remaining > 0) {
            cursor = cursor.plusDays(1);
            if (calendar.isBusinessDay(cursor.toLocalDate())) {
                remaining--;
            }
        }
        return cursor;
    }
}

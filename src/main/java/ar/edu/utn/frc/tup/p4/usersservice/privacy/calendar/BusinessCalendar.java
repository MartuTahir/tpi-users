package ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

/**
 * A business calendar: weekends plus the organization's non-business dates.
 *
 * @param nonBusinessDays holidays and other non-business dates of the organization
 */
public record BusinessCalendar(Set<LocalDate> nonBusinessDays) {

    /** Compact constructor copying the set defensively. */
    public BusinessCalendar {
        nonBusinessDays = Set.copyOf(nonBusinessDays);
    }

    /** @return a calendar with weekends only */
    public static BusinessCalendar weekendsOnly() {
        return new BusinessCalendar(Set.of());
    }

    /**
     * @param day a date
     * @return true when it is neither a weekend nor a configured non-business day
     */
    public boolean isBusinessDay(LocalDate day) {
        DayOfWeek dow = day.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !nonBusinessDays.contains(day);
    }
}

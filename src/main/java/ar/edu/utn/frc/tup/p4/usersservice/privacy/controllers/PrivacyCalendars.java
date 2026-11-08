package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar.BusinessCalendarStore;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.CalendarDay;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.CalendarResponse;

import java.util.List;
import java.util.UUID;

/** Converts the business calendar to and from its body. */
final class PrivacyCalendars {

    private PrivacyCalendars() {
    }

    /**
     * @param store    the calendar store
     * @param scopeKey organization id or PLATFORM
     * @return the non-business dates
     */
    static CalendarResponse of(BusinessCalendarStore store, String scopeKey) {
        return new CalendarResponse(store.entries(scopeKey).stream()
                .map(entry -> new CalendarDay(entry.day(), entry.description())).toList());
    }

    /**
     * @param store    the calendar store
     * @param scopeKey organization id or PLATFORM
     * @param days     the new non-business dates
     * @param actorId  who changes them
     * @return the stored calendar
     */
    static CalendarResponse replace(BusinessCalendarStore store, String scopeKey,
                                    List<CalendarDay> days, UUID actorId) {
        store.replace(scopeKey, days.stream().map(day -> new BusinessCalendarStore.Entry(
                day.day(), day.description())).toList(), actorId);
        return of(store, scopeKey);
    }
}

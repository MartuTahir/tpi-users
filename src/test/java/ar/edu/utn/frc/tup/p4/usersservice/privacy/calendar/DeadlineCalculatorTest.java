package ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DeadlineCalculatorTest {

    private static final ZoneId ZONE = ZoneId.of("America/Argentina/Cordoba");
    private final DeadlineCalculator calculator = new DeadlineCalculator(ZONE);

    private static Instant at(String isoLocal) {
        return LocalDateTime.parse(isoLocal).atZone(ZONE).toInstant();
    }

    @Test
    void accessCountsTenCalendarDaysIncludingWeekends() {
        var d = calculator.compute(DataRequestType.ACCESS, at("2026-11-02T10:00:00"), BusinessCalendar.weekendsOnly());

        assertThat(d.dueAt()).isEqualTo(at("2026-11-12T10:00:00"));
        assertThat(d.warningAt()).isEqualTo(at("2026-11-09T10:00:00"));
    }

    @Test
    void otherTypesCountFiveBusinessDaysSkippingTheWeekend() {
        // Thursday 2026-11-05 + 5 business days = Thursday 2026-11-12; day 3 = Tuesday 10th
        var d = calculator.compute(DataRequestType.ERASURE, at("2026-11-05T09:30:00"), BusinessCalendar.weekendsOnly());

        assertThat(d.dueAt()).isEqualTo(at("2026-11-12T09:30:00"));
        assertThat(d.warningAt()).isEqualTo(at("2026-11-10T09:30:00"));
    }

    @Test
    void holidaysOfTheOrganizationAreSkipped() {
        var calendar = new BusinessCalendar(Set.of(LocalDate.of(2026, 11, 9)));
        // Friday 6th, skipping Monday 9th: 10, 11, 12, 13, 16
        var d = calculator.compute(DataRequestType.RECTIFICATION, at("2026-11-06T12:00:00"), calendar);

        assertThat(d.dueAt()).isEqualTo(at("2026-11-16T12:00:00"));
    }

    @Test
    void aRequestReceivedOnAWeekendStartsCountingOnTheNextBusinessDay() {
        // Saturday 2026-11-07: business days are 9, 10, 11, 12, 13
        var d = calculator.compute(DataRequestType.OBJECTION, at("2026-11-07T12:00:00"), BusinessCalendar.weekendsOnly());

        assertThat(d.dueAt()).isEqualTo(at("2026-11-13T12:00:00"));
    }

    @Test
    void overdueAndRemainingAreConsistent() {
        Instant due = Instant.parse("2026-11-12T00:00:00Z");

        assertThat(DeadlineCalculator.isOverdue(due, due.plusSeconds(1))).isTrue();
        assertThat(DeadlineCalculator.isOverdue(due, due)).isFalse();
        assertThat(DeadlineCalculator.remaining(due, due.plusSeconds(60))).isEqualTo(Duration.ZERO);
        assertThat(DeadlineCalculator.remaining(due, due.minusSeconds(60))).isEqualTo(Duration.ofSeconds(60));
    }
}

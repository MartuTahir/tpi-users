package ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Non-business dates of a scope (an organization, or the platform). */
@Repository
public class BusinessCalendarStore {

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Clock. */
    private final Clock clock;

    /**
     * A non-business date.
     *
     * @param day         the date
     * @param description what it is
     */
    public record Entry(LocalDate day, String description) { }

    /**
     * @param jdbcTemplate JDBC access
     * @param timeSource   clock
     */
    public BusinessCalendarStore(JdbcTemplate jdbcTemplate, Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.clock = timeSource;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the calendar used to compute deadlines
     */
    public BusinessCalendar load(String scopeKey) {
        Set<LocalDate> days = new HashSet<>();
        entries(scopeKey).forEach(entry -> days.add(entry.day()));
        return new BusinessCalendar(days);
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the configured non-business dates, in order
     */
    public List<Entry> entries(String scopeKey) {
        return jdbc.query("SELECT day, description FROM privacy_business_calendar "
                + "WHERE scope_key = ? ORDER BY day", (rs, row) -> new Entry(
                rs.getObject("day", LocalDate.class), rs.getString("description")), scopeKey);
    }

    /**
     * Replaces the whole calendar of the scope.
     *
     * @param scopeKey organization id or PLATFORM
     * @param entries  the new non-business dates
     * @param actorId  who changed it
     */
    @Transactional
    public void replace(String scopeKey, List<Entry> entries, UUID actorId) {
        jdbc.update("DELETE FROM privacy_business_calendar WHERE scope_key = ?", scopeKey);
        for (Entry entry : entries) {
            jdbc.update("INSERT INTO privacy_business_calendar (scope_key, day, description, "
                    + "created_by, created_at) VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE "
                    + "description = VALUES(description)", scopeKey, entry.day(), entry.description(),
                    actorId.toString(), LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        }
    }
}

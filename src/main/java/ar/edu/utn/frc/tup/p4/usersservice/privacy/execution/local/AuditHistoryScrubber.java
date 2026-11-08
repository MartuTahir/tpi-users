package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Cleans the {@code users_audit} snapshots of an erased person: the history
 * keeps its shape (who changed what, when) but no longer carries the name,
 * e-mail, student number or linked accounts of the person. The originals live
 * only in the sealed identity until its term ends.
 */
@Component
public class AuditHistoryScrubber {

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** @param jdbcTemplate JDBC access */
    public AuditHistoryScrubber(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * @param userId     the erased person
     * @param firstNames pseudonym first name
     * @param lastNames  pseudonym last name
     * @param email      the undeliverable e-mail
     * @return how many snapshots were cleaned
     */
    public int scrub(UUID userId, String firstNames, String lastNames, String email) {
        return jdbc.update("UPDATE users_audit SET first_names = ?, last_names = ?, email = ?, "
                + "legajo = NULL, secondary_email = NULL, google_sub = NULL, google_email = NULL, "
                + "github_username = NULL, avatar_ref = NULL, banner_ref = NULL WHERE id = ?",
                firstNames, lastNames, email, userId.toString());
    }
}

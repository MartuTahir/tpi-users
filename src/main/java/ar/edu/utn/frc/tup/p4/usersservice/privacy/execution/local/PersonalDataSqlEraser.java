package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Applies the steps of the erasure plan with plain JDBC, outside JPA: the
 * Hibernate audit listener is never touched to erase. The caller runs one
 * category per transaction. Table and column names come from the plan resource
 * (trusted), values are always bound.
 */
@SuppressWarnings({"PMD.AvoidFieldNameMatchingMethodName", "PMD.AvoidDuplicateLiterals",
        "PMD.UseStringBufferForStringAppends"})
@Component
public class PersonalDataSqlEraser {

    /** Delete rows. */
    private static final String DELETE = "DELETE";

    /** Delete rows keyed by the primary e-mail. */
    private static final String DELETE_EMAIL = "DELETE_EMAIL";

    /** Replace the user id with a random one. */
    private static final String DISSOCIATE = "DISSOCIATE";

    /** Replace the e-mail with an undeliverable one. */
    private static final String REDACT_EMAIL = "REDACT_EMAIL";

    /** Parameter prefix: term counted from a column of the row. */
    private static final String FROM_COLUMN = "column:";

    /** Parameter prefix: term counted from now. */
    private static final String FROM_NOW = "now:";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** @param jdbcTemplate JDBC access */
    public PersonalDataSqlEraser(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * Runs the plan steps of one category for one person.
     *
     * @param category A or B
     * @param userId   the person
     * @param email    the primary e-mail of the person (for the steps keyed by e-mail)
     * @return rows affected per table
     */
    public Map<String, Integer> apply(char category, UUID userId, String email) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        String pseudonym = UUID.randomUUID().toString();
        for (ErasurePlan.Step step : ErasurePlan.of(category)) {
            int rows = switch (step.action()) {
                case DELETE -> jdbc.update("DELETE FROM " + step.table() + " WHERE " + step.key() + " = ?",
                        userId.toString());
                case DELETE_EMAIL -> jdbc.update("DELETE FROM " + step.table() + " WHERE " + step.key()
                        + " = ?", email);
                case DISSOCIATE -> dissociate(step, userId, pseudonym);
                case REDACT_EMAIL -> jdbc.update("UPDATE " + step.table() + " SET " + step.key()
                        + " = CONCAT('erased+', UUID(), '@invalid') WHERE " + step.key() + " = ?", email);
                default -> throw new IllegalStateException("Unknown action " + step.action());
            };
            counts.merge(step.table(), rows, Integer::sum);
        }
        return counts;
    }

    private int dissociate(ErasurePlan.Step step, UUID userId, String pseudonym) {
        String purge = step.param();
        String set = step.key() + " = ?";
        if (purge.startsWith(FROM_COLUMN)) {
            String[] parts = purge.substring(FROM_COLUMN.length()).split(":");
            set += ", purge_after = DATE_ADD(" + parts[0] + ", INTERVAL " + Integer.parseInt(parts[1]) + " DAY)";
        } else if (purge.startsWith(FROM_NOW)) {
            set += ", purge_after = DATE_ADD(NOW(6), INTERVAL "
                    + Integer.parseInt(purge.substring(FROM_NOW.length())) + " DAY)";
        }
        return jdbc.update("UPDATE " + step.table() + " SET " + set + " WHERE " + step.key() + " = ?",
                pseudonym, userId.toString());
    }
}

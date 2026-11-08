package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The erasure plan of users-service: for each table the category, the action
 * and the column that holds the person. Read from
 * {@code privacy/users-erasure-plan.txt}; {@code InventoryCoverageIT} checks
 * that every table that must be erased appears in it.
 */
@SuppressWarnings({"PMD.AvoidFieldNameMatchingMethodName", "PMD.CommentSize"})
public final class ErasurePlan {

    /** Position of the category. */
    private static final int CATEGORY = 0;

    /** Position of the action. */
    private static final int ACTION = 1;

    /** Position of the table. */
    private static final int TABLE = 2;

    /** Position of the key column. */
    private static final int KEY = 3;

    /** Position of the parameter. */
    private static final int PARAM = 4;

    /** Minimum number of columns of a line. */
    private static final int COLUMNS = 5;

    /** The steps, in file order. */
    private static final List<Step> STEPS = load();

    /**
     * One step.
     *
     * @param category A, B, C or D
     * @param action   DELETE, DELETE_EMAIL, DISSOCIATE or REDACT_EMAIL
     * @param table    the table
     * @param key      the column that holds the person
     * @param param    action parameter, or empty
     */
    public record Step(char category, String action, String table, String key, String param) { }

    private ErasurePlan() {
    }

    /** @return every step of the plan */
    public static List<Step> steps() {
        return STEPS;
    }

    /**
     * @param category A, B, C or D
     * @return the steps of one category, in order
     */
    public static List<Step> of(char category) {
        return STEPS.stream().filter(step -> step.category() == category).toList();
    }

    private static List<Step> load() {
        try (InputStream in = ErasurePlan.class.getResourceAsStream("/privacy/users-erasure-plan.txt");
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return reader.lines().filter(line -> !line.isBlank() && line.charAt(0) != '#')
                    .map(ErasurePlan::parse).toList();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the erasure plan", e);
        }
    }

    private static Step parse(String line) {
        String[] parts = line.split("\\|", -1);
        if (parts.length < COLUMNS) {
            throw new IllegalStateException("Bad erasure plan line: " + line);
        }
        return new Step(parts[CATEGORY].trim().charAt(0), parts[ACTION].trim(), parts[TABLE].trim(),
                parts[KEY].trim(), parts[PARAM].trim());
    }
}

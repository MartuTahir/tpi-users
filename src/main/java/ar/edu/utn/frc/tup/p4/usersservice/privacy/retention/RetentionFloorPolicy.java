package ar.edu.utn.frc.tup.p4.usersservice.privacy.retention;

/**
 * Validates a term (in days) an organization sets for a kind of data against
 * the platform floors. A: only shortened. B: never 0, not below the floor.
 * C: below the recommended value needs a justification and a second admin.
 * D: never 0. Fixed-term data: 1 up to the fixed term, no floors.
 */
public final class RetentionFloorPolicy {

    /** Category A: deleted at once. */
    private static final char CATEGORY_A = 'A';

    /** Category C: block, then delete or anonymize. */
    private static final char CATEGORY_C = 'C';

    /**
     * Outcome of a validation.
     *
     * @param allowed              false when the term is refused outright
     * @param needsJustification   the term must carry a justification
     * @param needsSecondApproval  a second org admin must approve
     * @param reason               stable code explaining a refusal or a flag
     */
    public record Verdict(boolean allowed, boolean needsJustification,
                          boolean needsSecondApproval, String reason) {

        static Verdict ok() {
            return new Verdict(true, false, false, "OK");
        }

        static Verdict refused(String code) {
            return new Verdict(false, false, false, code);
        }
    }

    /**
     * What the platform requires for a category.
     *
     * @param minDays         minimum term
     * @param recommendedDays recommended term
     */
    public record Floor(int minDays, int recommendedDays) { }

    private RetentionFloorPolicy() {
    }

    /**
     * @param category    A, B, C or D
     * @param termDays    the term the organization wants
     * @param floor       platform floor of the category
     * @param fixedTerm   the fixed term of the data, or null when editable
     * @param currentDays the term of the published template, or null
     * @return the verdict
     */
    public static Verdict check(char category, int termDays, Floor floor,
                                Integer fixedTerm, Integer currentDays) {
        if (termDays < 0) {
            return Verdict.refused("NEGATIVE_TERM");
        }
        if (fixedTerm != null) {
            return termDays >= 1 && termDays <= fixedTerm
                    ? Verdict.ok() : Verdict.refused("FIXED_TERM_ONLY_SHORTER");
        }
        if (category == CATEGORY_A) {
            return termDays == 0 ? Verdict.ok() : Verdict.refused("CATEGORY_A_NOT_EXTENDABLE");
        }
        return checkFloors(category, termDays, floor, currentDays);
    }

    private static Verdict checkFloors(char category, int termDays, Floor floor,
                                       Integer currentDays) {
        if (termDays == 0) {
            return Verdict.refused("TERM_CANNOT_BE_ZERO");
        }
        if (termDays < floor.minDays()) {
            return Verdict.refused("BELOW_PLATFORM_FLOOR");
        }
        if (category == CATEGORY_C && termDays < floor.recommendedDays()) {
            return new Verdict(true, true, true, "C_BELOW_RECOMMENDED");
        }
        if (currentDays != null && termDays > currentDays) {
            return new Verdict(true, true, false, "LONGER_THAN_PUBLISHED");
        }
        return Verdict.ok();
    }
}

package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

/** The data-subject rights a person can exercise. */
public enum DataRequestType {
    /** Access to the whole record (art. 14-15); answered within 10 calendar days. */
    ACCESS(true),
    /** Rectification of inaccurate data (art. 16). */
    RECTIFICATION(false),
    /** Update of outdated data (art. 16). */
    UPDATE(false),
    /** Erasure (art. 16). */
    ERASURE(false),
    /** Objection to a processing function. */
    OBJECTION(false),
    /** Withdrawal of a previous objection. */
    OBJECTION_LIFT(false),
    /** Restriction (blocking) of processing. */
    RESTRICTION(false);

    /** True when the deadline counts calendar days, else business days. */
    private final boolean calendarDays;

    DataRequestType(boolean useCalendarDays) {
        this.calendarDays = useCalendarDays;
    }

    /** @return true when the deadline counts calendar days */
    public boolean usesCalendarDays() {
        return calendarDays;
    }
}

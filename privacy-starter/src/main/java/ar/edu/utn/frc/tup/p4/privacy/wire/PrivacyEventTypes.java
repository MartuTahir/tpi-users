package ar.edu.utn.frc.tup.p4.privacy.wire;

/** Event names of the catalog that exist in 0.1.0 (requests and tasks). */
public final class PrivacyEventTypes {

    /** Topic every privacy event travels on. */
    public static final String TOPIC = "privacy.events";

    /** A request was received. */
    public static final String REQUEST_RECEIVED = "DATA_RIGHTS_REQUEST_RECEIVED";

    /** The identity was verified. */
    public static final String REQUEST_IDENTITY_VERIFIED =
            "DATA_RIGHTS_REQUEST_IDENTITY_VERIFIED";

    /** The resolver asked the person for information; the deadline keeps running. */
    public static final String REQUEST_INFO_REQUESTED =
            "DATA_RIGHTS_REQUEST_INFO_REQUESTED";

    /** The request was approved. */
    public static final String REQUEST_APPROVED = "DATA_RIGHTS_REQUEST_APPROVED";

    /** The request was rejected with norm and reason. */
    public static final String REQUEST_REJECTED = "DATA_RIGHTS_REQUEST_REJECTED";

    /** The person desisted. */
    public static final String REQUEST_CANCELLED = "DATA_RIGHTS_REQUEST_CANCELLED";

    /** The request was completed. */
    public static final String REQUEST_COMPLETED = "DATA_RIGHTS_REQUEST_COMPLETED";

    /** The legal deadline passed; the request stays open. */
    public static final String REQUEST_EXPIRED = "DATA_RIGHTS_REQUEST_EXPIRED";

    /** Reminder before the deadline. */
    public static final String REQUEST_DEADLINE_WARNING =
            "DATA_RIGHTS_REQUEST_DEADLINE_WARNING";

    /** A task was issued to admins. */
    public static final String TASK_ISSUED = "PRIVACY_TASK_ISSUED";

    /** A task was completed by one admin. */
    public static final String TASK_COMPLETED = "PRIVACY_TASK_COMPLETED";

    /** A task was cancelled. */
    public static final String TASK_CANCELLED = "PRIVACY_TASK_CANCELLED";

    /** A task expired. */
    public static final String TASK_EXPIRED = "PRIVACY_TASK_EXPIRED";

    private PrivacyEventTypes() {
    }
}
